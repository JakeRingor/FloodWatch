package com.example.floodwatch.ui

import com.example.floodwatch.data.AppLocation
import com.example.floodwatch.data.ElevationApi
import com.example.floodwatch.data.FloodReport
import com.example.floodwatch.data.ReportRepository
import com.example.floodwatch.data.ReportDraft
import com.example.floodwatch.data.ReportDraftStore
import com.example.floodwatch.data.SupabaseClient
import com.example.floodwatch.data.launchResidentChannel
import com.example.floodwatch.ml.FloodClassifier
import com.example.floodwatch.ml.WheelAnalysis
import com.example.floodwatch.R
import com.example.floodwatch.util.UiError
import com.example.floodwatch.util.toUiError

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Typeface
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.SupportMapFragment
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.postgresChangeFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ReportFragment : Fragment(), OnMapReadyCallback {

    private var capturedBitmap: Bitmap? = null
    private var submission: ReportRepository.Submission? = null
    private var draftOwner: String? = null
    private var restoredJpeg = ""
    private var draftTime = 0L
    private var confirming = false
    private var submitting = false
    private var analysisJob: Job? = null
    private var analysisText = ""
    private var completedFloodDetection: Boolean? = null
    private var wheelPreview: Bitmap? = null
    private var wheelText = ""
    private var wheelCount: Int? = null
    private var wheelConfidence: Float? = null
    private var wheelSubmergedFraction: Float? = null
    private var wheelEstimatedDepthCm: Float? = null

    private lateinit var textViewAddress: TextView
    private lateinit var radioGroupFloodLevel: RadioGroup
    private lateinit var textVehiclePassability: TextView
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private var mGoogleMap: GoogleMap? = null
    private var btnAutoDetect: MaterialButton? = null
    private var locationRequest: CancellationTokenSource? = null

    private var currentLat = 0.0
    private var currentLng = 0.0
    private var currentElevationMeters: Double? = null
    private var currentElevationAccuracyMeters: Float? = null
    private var currentElevationSource = ElevationSource.UNAVAILABLE
    private var locationDetected = false

    private val elevationApi: ElevationApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.open-meteo.com/")
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(ElevationApi::class.java)
    }

    private val cameraPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                launchCamera()
            } else {
                Toast.makeText(
                    requireContext(),
                    "Camera permission denied",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

    private val cameraLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == android.app.Activity.RESULT_OK) {
                val path = result.data
                    ?.getStringExtra(CameraCaptureActivity.EXTRA_PHOTO_PATH)

                val bitmap = path?.let(CameraCaptureActivity::decodeOrientedBitmap)
                path?.let { temporaryPath ->
                    val removed = runCatching { File(temporaryPath).delete() }.getOrDefault(false)
                    if (!removed) Log.w("FloodWatch", "Could not remove the temporary camera file")
                }

                if (bitmap != null) {
                    showCapturedPhoto(bitmap)
                } else {
                    Toast.makeText(
                        requireContext(),
                        "Could not load photo",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

    private val imagePickerLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@registerForActivityResult

            viewLifecycleOwner.lifecycleScope.launch {
                val bitmap = withContext(Dispatchers.IO) {
                    runCatching { decodeSelectedImage(uri) }.getOrNull()
                }
                if (bitmap != null) {
                    showCapturedPhoto(bitmap)
                } else {
                    Toast.makeText(
                        requireContext(),
                        "Could not load selected image",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

    private val requestPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted ->
            if (isGranted) {
                getCurrentLocation()
            } else {
                resetAutoDetectButton()
                Toast.makeText(
                    requireContext(),
                    "Location permission denied",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val view = inflater.inflate(
            R.layout.fragment_report,
            container,
            false
        )

        fusedLocationClient =
            LocationServices.getFusedLocationProviderClient(requireActivity())

        textViewAddress = view.findViewById(R.id.textViewAddress)
        btnAutoDetect = view.findViewById(R.id.buttonAutoDetect)

        radioGroupFloodLevel =
            view.findViewById(R.id.radioGroupFloodLevel)

        textVehiclePassability =
            view.findViewById(R.id.textVehiclePassability)

        setupFloodParameter()

        view.findViewById<MaterialButton>(R.id.buttonGallery)
            .setOnClickListener {
                detectLocationBeforeCamera()
            }

        view.findViewById<MaterialButton>(R.id.buttonUploadImage)
            .setOnClickListener {
                imagePickerLauncher.launch("image/*")
            }

        view.findViewById<MaterialButton>(R.id.buttonSubmit)
            .setOnClickListener {
                showReportDetailsDialog()
            }

        btnAutoDetect?.setOnClickListener {
            checkLocationPermission()
        }

        return view
    }

    private fun decodeSelectedImage(uri: Uri): Bitmap {
        val resolver = requireContext().contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(resolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                val largestSide = maxOf(width, height)
                if (largestSide > MAX_SELECTED_IMAGE_SIDE) {
                    val scale = MAX_SELECTED_IMAGE_SIDE.toFloat() / largestSide
                    decoder.setTargetSize(
                        (width * scale).toInt().coerceAtLeast(1),
                        (height * scale).toInt().coerceAtLeast(1)
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri).use { input ->
            checkNotNull(input) { "Unable to open selected image" }
            BitmapFactory.decodeStream(input, null, bounds)
        }
        var sampleSize = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > MAX_SELECTED_IMAGE_SIDE) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return resolver.openInputStream(uri).use { input ->
            checkNotNull(input) { "Unable to reopen selected image" }
            checkNotNull(BitmapFactory.decodeStream(input, null, options)) {
                "Unsupported image format"
            }
        }
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?
    ) {
        super.onViewCreated(view, savedInstanceState)
        textViewAddress.isSaveEnabled = false
        renderPhotoPreview()
        if (submission?.pending == null) capturedBitmap?.let { showCapturedPhoto(it) }
        restoreDraft(view)

        // The report screen only needs a location preview and a marker. Lite mode
        // renders that much faster on a cold cache than creating a second fully
        // interactive map (the Home screen already owns the full map).
        val mapFragment =
            childFragmentManager.findFragmentByTag(REPORT_MAP_TAG)
                    as? SupportMapFragment
                ?: SupportMapFragment.newInstance(
                    GoogleMapOptions()
                        .liteMode(true)
                        .mapType(GoogleMap.MAP_TYPE_NORMAL)
                        .zoomControlsEnabled(false)
                        .compassEnabled(false)
                ).also { fragment ->
                    childFragmentManager.beginTransaction()
                        .replace(R.id.map, fragment, REPORT_MAP_TAG)
                        .commitNow()
                }

        mapFragment.getMapAsync { map ->
            if (this.view === view) onMapReady(map)
        }
    }

    private fun snapshot(owner: String, pending: FloodReport?) = ReportDraft(
        owner, textViewAddress.text.toString(), currentLat, currentLng, locationDetected,
        selectedFloodDepthRange(), currentElevationMeters, currentElevationAccuracyMeters,
        currentElevationSource.name, wheelCount, wheelConfidence, wheelSubmergedFraction,
        wheelEstimatedDepthCm, analysisText, wheelText, pending,
        draftTime.takeIf { it != 0L } ?: System.currentTimeMillis(), restoredJpeg,
        floodDetected = completedFloodDetection, analysisVersion = ANALYSIS_VERSION
    )

    override fun onPause() {
        val owner = draftOwner
        val photo = capturedBitmap
        if (owner != null && photo != null && !submitting) {
            ReportDraftStore.save(requireContext().applicationContext, snapshot(owner, submission?.pending), photo)
        }
        super.onPause()
    }

    private fun restoreDraft(root: View) {
        val app = requireContext().applicationContext
        val submit = root.findViewById<View>(R.id.buttonSubmit)
        submit.isEnabled = false
        setDraftControls(root, false)
        viewLifecycleOwner.lifecycleScope.launch {
            val owner = (requireActivity() as HomeActivity).awaitResidentId()
            val auth = SupabaseClient.client.auth
            if (auth.currentUserOrNull()?.id != owner) return@launch
            draftOwner = owner
            val saved = ReportDraftStore.load(app, owner)
            if (auth.currentUserOrNull()?.id != owner) return@launch
            submit.isEnabled = true
            setDraftControls(root, true)
            if (saved == null || capturedBitmap != null || locationDetected) return@launch
            val (draft, photo) = saved
            restoredJpeg = draft.jpeg
            draftTime = draft.savedAt
            capturedBitmap = photo
            submission = draft.pending?.let { ReportRepository.Submission(owner, it) }
            locationDetected = draft.located
            currentLat = draft.latitude
            currentLng = draft.longitude
            currentElevationMeters = draft.elevation
            currentElevationAccuracyMeters = draft.accuracy
            currentElevationSource = ElevationSource.entries.firstOrNull { it.name == draft.source }
                ?: ElevationSource.UNAVAILABLE
            textViewAddress.text = if (draft.located &&
                (draft.address.isBlank() || draft.address == getString(R.string.detecting_location))
            ) coordinateAddress(currentLat, currentLng) else draft.address
            if (draft.located) {
                btnAutoDetect?.setText(R.string.redetect_location)
                mGoogleMap?.addMarker(MarkerOptions().position(LatLng(currentLat, currentLng)))
            }
            // Older drafts have a numeric range, not a resident observation.
            legacyDepth = draft.depth.takeIf { it in legacyRanges }
            radioGroupFloodLevel.check(depthOptions.entries.firstOrNull {
                getString(it.value.first) == draft.depth
            }?.key ?: View.NO_ID)
            completedFloodDetection = draft.floodDetected
            // A legacy or interrupted draft has no completed decision; never infer it from UI text.
            // Wheel overlays are not stored in the original JPEG. Rebuild them for editable drafts.
            // Pending uploads, however, must be retried with the original saved report.
            if (draft.pending == null &&
                (draft.floodDetected == null || draft.analysisVersion != ANALYSIS_VERSION || (draft.wheels ?: 0) > 0)) {
                showCapturedPhoto(photo)
                setDraftControls(root, true)
                return@launch
            }
            wheelCount = draft.wheels
            wheelConfidence = draft.confidence
            wheelSubmergedFraction = draft.submerged
            wheelEstimatedDepthCm = draft.estimate
            analysisText = draft.analysis.takeUnless { it == "Analyzing photo…" }.orEmpty()
            wheelText = draft.wheelText.substringBefore("\nFlood Depth Parameter selected automatically.").takeUnless { it == "Checking for wheels…" }.orEmpty()
            if (draft.pending == null && draft.estimate != null &&
                !WheelAnalysis.allowDepth(draft.floodDetected == true, draft.confidence)) {
                wheelEstimatedDepthCm = null
                wheelSubmergedFraction = null
                wheelText = getString(R.string.report_no_depth)
            }
            renderPhotoPreview()
            setDraftControls(root, true)
        }
    }

    private fun setDraftControls(root: View, enabled: Boolean) {
        root.findViewById<View>(R.id.buttonGallery).isEnabled = enabled
        root.findViewById<View>(R.id.buttonUploadImage).isEnabled = enabled
        // A retry must match the already uploaded paths and original observation.
        val editable = enabled && submission?.pending == null
        btnAutoDetect?.isEnabled = editable && locationRequest == null
        for (i in 0 until radioGroupFloodLevel.childCount) {
            radioGroupFloodLevel.getChildAt(i).isEnabled = editable
        }
    }

    // Observations are ordinal, not conversions to centimetres.
    private val depthOptions = mapOf(
        R.id.radioDepthAnkle to (R.string.report_depth_ankle to "LOW"),
        R.id.radioDepthLeg to (R.string.report_depth_leg to "MODERATE"),
        R.id.radioDepthKnee to (R.string.report_depth_knee to "HIGH"),
        R.id.radioDepthThigh to (R.string.report_depth_thigh to "CRITICAL"),
        R.id.radioDepthWaist to (R.string.report_depth_waist to "CRITICAL"),
        R.id.radioDepthAboveWaist to (R.string.report_depth_abovewaist to "CRITICAL")
    )
    private val legacyRanges = setOf("0-5 cm", "6-15 cm", "16-30 cm", "31-50 cm", "50+ cm")
    private var legacyDepth: String? = null

    private fun setupFloodParameter() {
        radioGroupFloodLevel.setOnCheckedChangeListener { _, id ->
            if (id != View.NO_ID) legacyDepth = null
            textVehiclePassability.setText(R.string.report_depth_hint)
        }
    }

    private fun selectedFloodDepthRange(): String =
        depthOptions[radioGroupFloodLevel.checkedRadioButtonId]?.let { getString(it.first) }
            ?: legacyDepth.orEmpty()

    private fun selectedFloodLevel(): String =
        depthOptions[radioGroupFloodLevel.checkedRadioButtonId]?.second ?: when (legacyDepth) {
            "16-30 cm" -> "MODERATE"
            "31-50 cm" -> "HIGH"
            "50+ cm" -> "CRITICAL"
            else -> "LOW"
        }

    private fun selectedSeverity(): Int {
        return when (selectedFloodLevel()) {
            "MODERATE" -> 2
            "HIGH" -> 3
            "CRITICAL" -> 4
            else -> 1
        }
    }

    private fun vehiclePassabilityFor(depthRange: String): String {
        return when (depthRange) {
            "6-15 cm" -> "Motorcycles not advised"
            "16-30 cm" -> "Small cars not advised"
            "31-50 cm" -> "Only large vehicles"
            "50+ cm" -> "Not passable"
            "0-5 cm" -> "Passable"
            else -> "Do not cross floodwater"
        }
    }

    private fun launchCamera() {
        cameraLauncher.launch(
            android.content.Intent(
                requireContext(),
                CameraCaptureActivity::class.java
            )
        )
    }

    private fun detectLocationBeforeCamera() {
        if (locationDetected) {
            requestCameraPermissionOrLaunch()
        } else {
            Toast.makeText(
                requireContext(),
                "Please tap Auto Detect Location before opening the camera",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun requestCameraPermissionOrLaunch() {
        if (
            ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            launchCamera()
        } else {
            cameraPermissionLauncher.launch(
                Manifest.permission.CAMERA
            )
        }
    }

    private fun renderPhotoPreview() {
        val root = view ?: return
        val hasPhoto = capturedBitmap != null
        root.findViewById<ImageView>(R.id.capturedPhotoPreview).apply {
            setImageBitmap(wheelPreview ?: capturedBitmap)
            contentDescription = getString(R.string.res_zoom)
            setOnClickListener { ReportPhoto.open(it) }
            visibility = if (hasPhoto) View.VISIBLE else View.GONE
        }
        root.findViewById<View>(R.id.capturePlaceholder).visibility = if (hasPhoto) View.GONE else View.VISIBLE
        root.findViewById<TextView>(R.id.captureTitle).text = if (hasPhoto) "Review Your Photo" else "Capture Visual Proof"
        root.findViewById<TextView>(R.id.photoAnalysisResult).apply {
            val notice = if (draftTime == 0L) "" else {
                val time = java.text.DateFormat.getDateTimeInstance().format(Date(draftTime))
                if (submission?.pending != null) "Pending report from $time. Submit checks the original report first."
                else "Draft from $time. Confirm the location and current conditions before submitting."
            }
            text = listOf(notice, analysisText, wheelText).filter { it.isNotBlank() }.joinToString("\n\n")
            visibility = if (hasPhoto) View.VISIBLE else View.GONE
        }
        root.findViewById<MaterialButton>(R.id.buttonGallery).text = if (hasPhoto) "Retake Photo" else "Open Camera"
    }

    private suspend fun analyzeWheel(bitmap: Bitmap, assessment: FloodClassifier.Assessment) {
        val floodDetected = assessment.supportsDepth
        wheelText = "Checking for wheels…"
        renderPhotoPreview()
        try {
            val result = WheelAnalysis.analyze(requireContext().applicationContext, bitmap, assessment.fullScore)
            if (capturedBitmap !== bitmap) return
            val allowed = WheelAnalysis.allowDepth(floodDetected, result.highestConfidence)
                && result.estimatedDepthCm != null && result.submergedFraction != null
            wheelPreview = result.preview.takeIf { result.wheelCount > 0 }
            wheelText = when {
                result.wheelCount == 0 -> getString(R.string.res_wheel_missing)
                else -> result.description
            }
            wheelCount = result.wheelCount
            wheelConfidence = result.highestConfidence
            wheelSubmergedFraction = result.submergedFraction.takeIf { allowed }
            wheelEstimatedDepthCm = result.estimatedDepthCm.takeIf { allowed }
            completedFloodDetection = floodDetected
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (capturedBitmap === bitmap) {
                Log.e("FloodWatch", "Offline wheel detection failed", error)
                wheelText = "Wheel analysis unavailable. Try another photo. You can still report your observations."
            }
        }
    }

    private fun showCapturedPhoto(bitmap: Bitmap) {
        if (bitmap !== capturedBitmap) {
            submission = null
            restoredJpeg = ""
            draftTime = 0L
            view?.let { setDraftControls(it, true) }
        }
        completedFloodDetection = null
        wheelPreview = null
        wheelText = ""
        wheelCount = null
        wheelConfidence = null
        wheelSubmergedFraction = null
        wheelEstimatedDepthCm = null
        analysisJob?.cancel()
        capturedBitmap = bitmap
        analysisText = "Analyzing photo…"
        renderPhotoPreview()
        val appContext = requireContext().applicationContext
        analysisJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val assessment = withContext(Dispatchers.Default) {
                    FloodClassifier.assess(appContext, bitmap)
                }
                if (capturedBitmap === bitmap) {
                    val label = when {
                        assessment.supportsDepth -> R.string.report_possible_flood
                        assessment.possibleFlood -> R.string.report_partial_flood
                        else -> R.string.report_inconclusive
                    }
                    analysisText = getString(R.string.report_analysis_summary,
                        getString(label), assessment.fullScore * 100)
                    analyzeWheel(bitmap, assessment)
                    renderPhotoPreview()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("FloodWatch", "Photo analysis failed", error)
                if (capturedBitmap === bitmap) {
                    analysisText = "Photo analysis unavailable. You can still submit the conditions you observed."
                    renderPhotoPreview()
                }
            }
        }
    }


    override fun onMapReady(googleMap: GoogleMap) {
        mGoogleMap = googleMap
        googleMap.mapType = GoogleMap.MAP_TYPE_NORMAL

        mGoogleMap?.moveCamera(
            CameraUpdateFactory.newLatLngZoom(
                LatLng(AppLocation.LAT, AppLocation.LNG),
                AppLocation.DEFAULT_ZOOM
            )
        )

        setupRealtime()
    }

    private fun setupRealtime() {
        viewLifecycleOwner.lifecycleScope.launchResidentChannel("reports-channel") { channel ->
            val broadcastFlow =
                channel.postgresChangeFlow<PostgresAction.Insert>(
                    schema = "public"
                ) {
                    table = "flood_reports"
                }

            channel.subscribe()

            broadcastFlow.collect { action ->
                val data = action.record

                val lat =
                    data["latitude"]
                        ?.jsonPrimitive
                        ?.doubleOrNull ?: 0.0

                val lng =
                    data["longitude"]
                        ?.jsonPrimitive
                        ?.doubleOrNull ?: 0.0

                val address =
                    data["address"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?: "New Flood Report"

                activity?.runOnUiThread {
                    mGoogleMap?.addMarker(
                        MarkerOptions()
                            .position(LatLng(lat, lng))
                            .title(address)
                    )
                }
            }
        }
    }

    private fun checkLocationPermission() {
        if (
            ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            getCurrentLocation()
        } else {
            requestPermissionLauncher.launch(
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }
    }

    private fun canUpdateLocation(): Boolean = reportLocationEditable(
        view != null, draftOwner, SupabaseClient.client.auth.currentUserOrNull()?.id,
        confirming, submitting, submission?.pending != null
    )

    private fun getCurrentLocation() {
        if (!canUpdateLocation() || locationRequest != null) return
        btnAutoDetect?.isEnabled = false
        btnAutoDetect?.setText(R.string.detecting)

        val cancellationTokenSource =
            CancellationTokenSource()
        locationRequest = cancellationTokenSource

        // A callback can already be queued on the main thread when the view is destroyed.
        fun finishRequest(): Boolean {
            if (locationRequest !== cancellationTokenSource) return false
            locationRequest = null
            return canUpdateLocation()
        }

        try {
            fusedLocationClient.getCurrentLocation(
                Priority.PRIORITY_HIGH_ACCURACY,
                cancellationTokenSource.token
            ).addOnSuccessListener { location ->
                if (!finishRequest()) return@addOnSuccessListener
                if (location != null) {
                    val hasMslElevation =
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                                location.hasMslAltitude()

                    val elevation = when {
                        hasMslElevation -> location.mslAltitudeMeters
                        location.hasAltitude() -> location.altitude
                        else -> null
                    }

                    onLocationReceived(
                        location.latitude,
                        location.longitude,
                        elevation,
                        if (location.hasVerticalAccuracy()) {
                            location.verticalAccuracyMeters
                        } else {
                            null
                        },
                        hasMslElevation
                    )
                } else {
                    resetAutoDetectButton()
                }
            }.addOnFailureListener {
                if (finishRequest()) resetAutoDetectButton()
            }.addOnCanceledListener {
                if (finishRequest()) resetAutoDetectButton()
            }
        } catch (e: SecurityException) {
            if (finishRequest()) resetAutoDetectButton()
        }
    }

    private fun onLocationReceived(
        lat: Double,
        lng: Double,
        elevationMeters: Double?,
        elevationAccuracyMeters: Float?,
        elevationIsMsl: Boolean
    ) {
        currentLat = lat
        currentLng = lng
        currentElevationMeters = elevationMeters
        currentElevationAccuracyMeters = elevationAccuracyMeters
        currentElevationSource = when {
            elevationMeters == null -> ElevationSource.UNAVAILABLE
            elevationIsMsl -> ElevationSource.MSL
            else -> ElevationSource.GPS
        }
        locationDetected = true

        fetchTerrainElevation(lat, lng)

        val userLatLng = LatLng(lat, lng)

        mGoogleMap?.clear()
        mGoogleMap?.addMarker(
            MarkerOptions()
                .position(userLatLng)
                .title("Your Location")
        )

        mGoogleMap?.animateCamera(
            CameraUpdateFactory.newLatLngZoom(
                userLatLng,
                17f
            )
        )

        btnAutoDetect?.isEnabled = true
        btnAutoDetect?.setText(R.string.redetect_location)

        // Geocoding may be offline or never deliver its callback. Publish the GPS fix first.
        val addressView = textViewAddress
        addressView.text = coordinateAddress(lat, lng)
        val scope = viewLifecycleOwner.lifecycleScope
        val app = requireContext().applicationContext
        fun showAddress(value: String?) {
            if (addressView === textViewAddress && canUpdateLocation() && locationDetected && currentLat == lat &&
                currentLng == lng && !value.isNullOrBlank()) addressView.text = value
        }
        if (!Geocoder.isPresent()) return
        scope.launch {
            try {
                val geocoder = Geocoder(app, Locale.getDefault())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    geocoder.getFromLocation(lat, lng, 1) { addresses ->
                        scope.launch { showAddress(addresses.firstOrNull()?.getAddressLine(0)) }
                    }
                } else {
                    val address = withContext(Dispatchers.IO) {
                        @Suppress("DEPRECATION")
                        geocoder.getFromLocation(lat, lng, 1)?.firstOrNull()?.getAddressLine(0)
                    }
                    showAddress(address)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Keep the coordinate fallback.
            }
        }
    }

    private fun coordinateAddress(lat: Double, lng: Double) =
        "Lat: %.5f, Lng: %.5f".format(Locale.US, lat, lng)

    private fun resetAutoDetectButton() {
        btnAutoDetect?.isEnabled = true
        btnAutoDetect?.setText(R.string.auto_detect_location_title)
    }

    private fun fetchTerrainElevation(lat: Double, lng: Double) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val terrainElevation = elevationApi
                    .getElevation(lat, lng)
                    .elevation
                    .firstOrNull()

                // Ignore a late result if the user has already detected another point.
                if (
                    terrainElevation != null && locationDetected && canUpdateLocation() &&
                    currentLat == lat &&
                    currentLng == lng
                ) {
                    currentElevationMeters = terrainElevation
                    currentElevationAccuracyMeters = null
                    currentElevationSource = ElevationSource.TERRAIN_DEM
                }
            } catch (error: Exception) {
                // Keep the GPS/MSL reading as an offline fallback.
                Log.w(
                    "FloodWatch",
                    "Terrain elevation unavailable: ${error.message}"
                )
            }
        }
    }

    private fun showReportDetailsDialog() {
        if (confirming || submitting) return
        if (locationRequest != null) {
            Toast.makeText(requireContext(), R.string.detecting_location, Toast.LENGTH_SHORT).show()
            return
        }
        if (capturedBitmap == null || !locationDetected) {
            Toast.makeText(
                requireContext(),
                "Please capture a photo and detect location first",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val previous = submission?.pending
        if (previous == null && analysisJob?.isActive == true) {
            Toast.makeText(requireContext(), R.string.report_wait_analysis, Toast.LENGTH_SHORT).show()
            return
        }
        val depthRange = previous?.floodDepthRange ?: selectedFloodDepthRange()
        if (depthRange.isBlank()) {
            textVehiclePassability.setText(R.string.report_depth_required)
            radioGroupFloodLevel.requestRectangleOnScreen(
                android.graphics.Rect(0, 0, radioGroupFloodLevel.width, radioGroupFloodLevel.height)
            )
            Toast.makeText(requireContext(), R.string.report_depth_required, Toast.LENGTH_SHORT).show()
            return
        }
        val floodLevel = previous?.floodLevel ?: selectedFloodLevel()
        val severity = previous?.severity ?: selectedSeverity()
        val vehicleGuidance =
            vehiclePassabilityFor(depthRange)
        val wheelDepthLine = wheelEstimatedDepthCm
            ?.let { "\nWheel-estimated depth: %.1f cm".format(Locale.US, it) }
            .orEmpty()

        MaterialAlertDialogBuilder(
            requireContext(),
            R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
        )
            .setTitle("Confirm Flood Report")
            .setMessage(
                (if (previous == null) "" else "Check the original report and retry only if it was not saved.\n\n") +
                        "Flood depth: $depthRange\n" +
                        "Flood level: $floodLevel\n" +
                        "Vehicle guidance: $vehicleGuidance" + wheelDepthLine + "\n" +
                        formattedElevation()
            )
            .setPositiveButton("Submit") { _, _ ->
                submitReport(
                    level = floodLevel,
                    passability = vehicleGuidance,
                    depthRange = depthRange,
                    severity = severity
                )
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { confirming = false }
            .show()
        confirming = true
    }

    private fun addOverlayToBitmap(
        bitmap: Bitmap,
        address: String,
        hasWheelOverlay: Boolean
    ): Bitmap {
        val paint = Paint().apply {
            color = Color.WHITE
            textSize = maxOf(if (hasWheelOverlay) 12f else 24f, bitmap.width / 38f)
            typeface = Typeface.create(
                Typeface.DEFAULT,
                Typeface.BOLD
            )
            isAntiAlias = true
            setShadowLayer(
                3f,
                2f,
                2f,
                Color.BLACK
            )
        }

        val timestamp =
            SimpleDateFormat(
                "MMM dd, yyyy hh:mm a",
                Locale.getDefault()
            ).format(Date())

        val coordinates =
            "Coordinates: %.5f, %.5f".format(
                Locale.US,
                currentLat,
                currentLng
            )
        val lines = buildList {
            add(serviceAreaLabel())
            if (address != coordinateAddress(currentLat, currentLng)) add(address)
            add(coordinates)
            add(formattedElevation())
            wheelEstimatedDepthCm?.let {
                add("Est. %.1f cm (assumes 60 cm tire)".format(Locale.US, it))
            }
            add(timestamp)
        }
        val horizontalPadding = maxOf(24f, bitmap.width * 0.035f)
        val verticalPadding = maxOf(20f, bitmap.height * 0.025f)
        val lineSpacing = paint.textSize * 1.3f
        val panelHeight = verticalPadding * 2 + lineSpacing * lines.size
        // Keep the metadata panel off the wheel and waterline on the annotated copy.
        val extra = if (hasWheelOverlay) kotlin.math.ceil(panelHeight).toInt() else 0
        val result = createBitmap(bitmap.width, bitmap.height + extra)
        val canvas = Canvas(result)
        if (hasWheelOverlay) canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(bitmap, 0f, 0f, null)

        val backgroundPaint = Paint().apply {
            color = Color.argb(170, 0, 0, 0)
        }
        canvas.drawRect(
            0f,
            result.height - panelHeight,
            result.width.toFloat(),
            result.height.toFloat(),
            backgroundPaint
        )

        var baseline = result.height - panelHeight + verticalPadding + paint.textSize
        val maximumTextWidth = result.width - (horizontalPadding * 2)
        lines.forEach { line ->
            canvas.drawText(
                fitOverlayText(line, paint, maximumTextWidth),
                horizontalPadding,
                baseline,
                paint
            )
            baseline += lineSpacing
        }

        return result
    }

    private fun serviceAreaLabel(): String =
        "Service area: ${AppLocation.BARANGAY}, ${AppLocation.MUNICIPALITY}"

    private fun formattedElevation(): String {
        val elevation = currentElevationMeters ?: return "Elevation: unavailable"
        val reference = when (currentElevationSource) {
            ElevationSource.TERRAIN_DEM -> "terrain"
            ElevationSource.MSL -> "MSL"
            ElevationSource.GPS -> "GPS approx."
            ElevationSource.UNAVAILABLE -> ""
        }
        val accuracy = currentElevationAccuracyMeters
            ?.let { " ±%.0f m".format(Locale.US, it) }
            .orEmpty()
        return "Elevation: %.1f m $reference%s".format(
            Locale.US,
            elevation,
            accuracy
        )
    }

    private fun fitOverlayText(
        text: String,
        paint: Paint,
        maximumWidth: Float
    ): String {
        if (paint.measureText(text) <= maximumWidth) return text
        val ellipsis = "…"
        val availableWidth = maximumWidth - paint.measureText(ellipsis)
        val characterCount = paint.breakText(text, true, availableWidth, null)
        return text.take(characterCount.coerceAtLeast(0)) + ellipsis
    }

    private fun submitReport(
        level: String,
        passability: String,
        depthRange: String,
        severity: Int
    ) {
        val currentUserId =
            SupabaseClient.client.auth
                .currentUserOrNull()
                ?.id
                ?: return

        if (submitting || draftOwner != currentUserId) return
        val photo = capturedBitmap ?: return
        val app = requireContext().applicationContext
        val attempt = submission ?: ReportRepository.Submission(currentUserId).also { submission = it }
        if (attempt.owner != currentUserId) return
        submitting = true

        val progressBar =
            view?.findViewById<ProgressBar>(
                R.id.progressBar
            )

        val btnSubmit =
            view?.findViewById<MaterialButton>(
                R.id.buttonSubmit
            )

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                progressBar?.visibility = View.VISIBLE
                btnSubmit?.isEnabled = false
                view?.let { setDraftControls(it, false) }

                val lifecycle = viewLifecycleOwner.lifecycle
                val awaitForeground: suspend () -> Unit = { lifecycle.withResumed {} }
                val pending = attempt.pending
                if (pending != null) {
                    ReportRepository.retry(attempt, pending, awaitForeground)
                } else {
                    val draft = checkNotNull(ReportDraftStore.save(app, snapshot(currentUserId, null), photo).await())
                    restoredJpeg = draft.jpeg
                    val addressStr =
                        textViewAddress.text.toString()

                    val annotatedSource = wheelPreview ?: photo
                    val (originalImageBytes, annotatedImageBytes) = withContext(Dispatchers.Default) {
                        val originalBitmap = photo
                        val processedBitmap = addOverlayToBitmap(annotatedSource, addressStr, annotatedSource !== photo)
                        try {
                            val originalBytes = ByteArrayOutputStream().use { outputStream ->
                                check(originalBitmap.compress(Bitmap.CompressFormat.JPEG, 85, outputStream))
                                outputStream.toByteArray()
                            }
                            val annotatedBytes = ByteArrayOutputStream().use { outputStream ->
                                check(processedBitmap.compress(Bitmap.CompressFormat.JPEG, 85, outputStream))
                                outputStream.toByteArray()
                            }
                            originalBytes to annotatedBytes
                        } finally {
                            if (processedBitmap !== originalBitmap) processedBitmap.recycle()
                        }
                    }

                    val vehicleGuidance =
                        vehiclePassabilityFor(depthRange)

                    val report = FloodReport(
                        userId = currentUserId,
                        address = addressStr,
                        latitude = currentLat,
                        longitude = currentLng,
                        floodLevel = level,
                        floodDepthRange = depthRange,
                        elevationMeters = currentElevationMeters,
                        elevationAccuracyMeters = currentElevationAccuracyMeters?.toDouble(),
                        elevationSource = currentElevationSource.name,
                        passability = passability,
                        status = "pending",
                        severity = severity,
                        wheelCount = wheelCount,
                        wheelConfidence = wheelConfidence?.toDouble(),
                        wheelSubmergedPercent = wheelSubmergedFraction?.times(100)?.toDouble(),
                        wheelEstimatedDepthCm = wheelEstimatedDepthCm?.toDouble(),
                        description =
                            "Flood depth: $depthRange. " +
                                    "Vehicle guidance: $vehicleGuidance. " +
                                    (wheelEstimatedDepthCm?.let {
                                        "Wheel-estimated depth: %.1f cm. ".format(Locale.US, it)
                                    } ?: "") +
                                    formattedElevation()
                    )

                    ReportRepository.submit(
                        attempt,
                        originalImageBytes,
                        annotatedImageBytes,
                        report,
                        awaitForeground,
                        checkpoint = { candidate ->
                            checkNotNull(ReportDraftStore.save(app, draft.copy(pending = candidate), photo).await())
                        }
                    )
                }

                if (isAdded && capturedBitmap === photo) {
                    ReportDraftStore.clear(app, currentUserId)
                    restoredJpeg = ""
                    draftTime = 0L
                    submission = null
                    Toast.makeText(
                        requireContext(),
                        "✅ Report submitted successfully!",
                        Toast.LENGTH_LONG
                    ).show()

                    capturedBitmap = null
                    completedFloodDetection = null
                    wheelPreview = null
                    wheelText = ""
                    wheelCount = null
                    wheelConfidence = null
                    wheelSubmergedFraction = null
                    legacyDepth = null
                    radioGroupFloodLevel.clearCheck()
                    wheelEstimatedDepthCm = null
                    analysisJob?.cancel()
                    analysisText = ""
                    renderPhotoPreview()
                    locationDetected = false
                    currentElevationMeters = null
                    currentElevationAccuracyMeters = null
                    currentElevationSource = ElevationSource.UNAVAILABLE
                    mGoogleMap?.clear()

                    textViewAddress.setText(R.string.detecting_location)

                    resetAutoDetectButton()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(
                    "FloodWatch",
                    "Submit Error: ${e.message}"
                )

                if (isAdded && capturedBitmap === photo) {
                    if (attempt.pending == null) {
                        ReportDraftStore.save(app, snapshot(currentUserId, null), photo)
                    }
                    MaterialAlertDialogBuilder(
                        requireContext(),
                        R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
                    )
                        .setTitle(R.string.submission_error_title)
                        .setMessage(reportErrorMessage(e.toUiError()))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.retry) { _, _ ->
                            if (submission === attempt && capturedBitmap === photo) {
                                submitReport(level, passability, depthRange, severity)
                            }
                        }
                        .show()
                }
            } finally {
                submitting = false
                progressBar?.visibility = View.GONE
                btnSubmit?.isEnabled = true
                view?.let { setDraftControls(it, true) }
            }
        }
    }

    private fun reportErrorMessage(error: UiError): Int = when (error) {
        UiError.OFFLINE -> R.string.error_offline
        UiError.TIMEOUT -> R.string.error_timeout
        UiError.UNAUTHORIZED -> R.string.error_session_expired
        UiError.SERVER -> R.string.error_server
        UiError.UNKNOWN -> R.string.submission_error_generic
    }

    override fun onDestroyView() {
        val request = locationRequest
        locationRequest = null
        request?.cancel()
        completedFloodDetection = null
        analysisJob?.cancel()
        analysisJob = null
        mGoogleMap = null
        super.onDestroyView()
    }

    private enum class ElevationSource {
        UNAVAILABLE,
        TERRAIN_DEM,
        MSL,
        GPS
    }

    companion object {
        // Refresh editable photos after regional flood review changed. Preserve pending submissions.
        private const val ANALYSIS_VERSION = 7
        private const val REPORT_MAP_TAG = "report_location_map"
        private const val MAX_SELECTED_IMAGE_SIDE = 2048
    }
}

/** Ignore callbacks for a destroyed screen, a different resident or a frozen report. */
internal fun reportLocationEditable(
    hasView: Boolean,
    owner: String?,
    currentUser: String?,
    confirming: Boolean,
    submitting: Boolean,
    pending: Boolean
): Boolean = hasView && owner != null && owner == currentUser &&
    !confirming && !submitting && !pending
