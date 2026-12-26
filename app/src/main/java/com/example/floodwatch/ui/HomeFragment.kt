package com.example.floodwatch.ui

import androidx.core.view.isVisible
import com.example.floodwatch.BuildConfig
import com.example.floodwatch.data.ActiveAlerts
import com.example.floodwatch.data.AlertSeverity
import com.example.floodwatch.data.AppLocation
import com.example.floodwatch.data.FloodAlert
import com.example.floodwatch.data.FloodReport
import com.example.floodwatch.data.PermanentFloodZone
import com.example.floodwatch.data.OpenWeatherApi
import com.example.floodwatch.data.FloodRepository
import com.example.floodwatch.data.RetrofitInstance
import com.example.floodwatch.data.launchResidentChannel
import com.example.floodwatch.R

import android.Manifest
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.joinAll
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.floodwatch.databinding.FragmentHomeBinding
import com.example.floodwatch.util.ReportTimestampFormatter
import com.example.floodwatch.util.FloodReferenceCandidate
import com.example.floodwatch.util.FloodReferenceSelector
import com.example.floodwatch.util.PermanentFloodZoneResolver
import com.example.floodwatch.util.FloodRiskSelector
import com.example.floodwatch.util.PermanentZoneDisplayState
import com.google.android.gms.maps.*
import com.google.android.gms.maps.model.*
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.postgresChangeFlow
import java.net.URL
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.Date
import java.util.Locale

class HomeFragment : Fragment(), OnMapReadyCallback {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private var readyMap: GoogleMap? = null
    private var locationRequest: CancellationTokenSource? = null
    private var pendingCenter: LatLng? = null
    private val googleMap get() = checkNotNull(readyMap)
    private var refreshJob: Job? = null
    private var reportJob: Job? = null
    private var reportPending = false
    private var offline = false
    private val unavailable = mutableSetOf<Int>()
    private val alertModel get() = ViewModelProvider(requireActivity())[AlertsViewModel::class.java]
    private var featuredAlert: FloodAlert? = null
    private var alertDetails: androidx.appcompat.app.AlertDialog? = null
    private var currentOverlay: TileOverlay? = null
    private val floodReportMarkers = mutableListOf<Marker>()
    private var floodReferenceCircle: Circle? = null
    private var floodReferenceReport: FloodReport? = null
    private val permanentZoneCircles = mutableListOf<Circle>()
    private val permanentZoneByCircleId = mutableMapOf<String, PermanentFloodZone>()
    private var latestPermanentZones: List<PermanentFloodZone> = emptyList()
    private var activeReportsForZones: List<FloodReport> = emptyList()
    private var riskExpiry: Job? = null

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && _binding != null) fetchGpsAltitude()
        else _binding?.textViewElevation?.setText(R.string.gps_permission_required)
    }

    private val apiKey: String = BuildConfig.OPENWEATHER_API_KEY
    private var currentLayer = "precipitation_new"
    private var latestRainfallMm = 0.0

    private val serviceArea = "${AppLocation.BARANGAY}, ${AppLocation.MUNICIPALITY}"
    private val serviceAreaLocation = LatLng(AppLocation.LAT, AppLocation.LNG)

    private val weatherApi: OpenWeatherApi by lazy { RetrofitInstance.api }

    // [CnS] Requirement: Update every 15 mins to know flood conditions
    private val refreshInterval = 15 * 60 * 1000L
    private val handler = Handler(Looper.getMainLooper())

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (_binding != null) {
                refreshData()
                handler.postDelayed(this, refreshInterval)
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.mapView.onCreate(savedInstanceState)
        val currentView = binding
        binding.mapView.getMapAsync { map ->
            if (_binding === currentView) onMapReady(map)
        }
        binding.homeSwipe.setColorSchemeResources(R.color.home_dash_accent)
        binding.homeSwipe.setProgressBackgroundColorSchemeResource(R.color.home_dash_card)
        binding.homeSwipe.setOnRefreshListener { refreshData(manual = true) }
        binding.refreshHome.setOnClickListener { refreshData(manual = true) }
        binding.homeRetry.setOnClickListener { refreshData(manual = true) }
        observeReportChanges()
        observeConnectivity()
        setupClickListeners()
        ResidentTools.setupIntro(binding.introPanel)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                alertModel.activeAlerts.collect(::renderAlerts)
            }
        }
        binding.textViewStatus.text = getString(R.string.monitoring_service_area_format, serviceArea)
        binding.textViewRiskArea.text = serviceArea
        binding.textViewAlertDetails.paintFlags =
            binding.textViewAlertDetails.paintFlags or Paint.UNDERLINE_TEXT_FLAG
        binding.textViewRiskDetails.paintFlags =
            binding.textViewRiskDetails.paintFlags or Paint.UNDERLINE_TEXT_FLAG
    }

    private fun setupClickListeners() {
        binding.buttonZoomIn.setOnClickListener { zoomByStep(1f) }
        binding.buttonZoomOut.setOnClickListener { zoomByStep(-1f) }
        binding.buttonRainLayer.setOnClickListener {
            if (readyMap == null) return@setOnClickListener
            switchWeatherLayer("precipitation_new")
            if (latestRainfallMm <= 0.0) {
                Toast.makeText(
                    requireContext(),
                    "Rain layer is active. No rainfall is currently detected in this area.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        binding.buttonTempLayer.setOnClickListener { switchWeatherLayer("temp_new") }
        binding.buttonCloudLayer.setOnClickListener { switchWeatherLayer("clouds_new") }
        binding.buttonMyLocation.setOnClickListener { fetchGpsAltitude() }
        binding.textViewAlertDetails.setOnClickListener { showAlertDetails() }
        binding.textViewRiskDetails.setOnClickListener { showRiskDetails() }
    }

    private fun zoomByStep(step: Float) {
        val map = readyMap ?: return
        val current = map.cameraPosition
        val zoom = (current.zoom + step).coerceIn(map.minZoomLevel, map.maxZoomLevel)
        val target = com.google.android.gms.maps.model.CameraPosition.builder(current).zoom(zoom).build()
        map.moveCamera(CameraUpdateFactory.newCameraPosition(target))
    }

    override fun onMapReady(map: GoogleMap) {
        readyMap = map
        // A custom lower-right location button is used instead of Google's top-right button.
        googleMap.uiSettings.isMyLocationButtonEnabled = false

        // [CnS] Requirement: Include above sea level area (satellite/hybrid for prediction)
        // Keep the detailed satellite imagery requested for the dashboard.
        googleMap.mapType = GoogleMap.MAP_TYPE_HYBRID

        // Let the hybrid base tiles finish first. Loading traffic at the same time
        // competes with the cold satellite download after Clear Data.
        googleMap.isTrafficEnabled = false

        googleMap.moveCamera(
            CameraUpdateFactory.newLatLngZoom(
                pendingCenter ?: serviceAreaLocation,
                AppLocation.DEFAULT_ZOOM
            )
        )
        if (pendingCenter != null || locationRequest != null) enableLocationLayer()
        pendingCenter = null
        googleMap.setOnMapLoadedCallback {
            // This callback is only needed for the initial cold load.
            map.setOnMapLoadedCallback(null)
            if (readyMap === map) map.isTrafficEnabled = true
        }
        googleMap.setOnInfoWindowClickListener { marker ->
            (marker.tag as? FloodReport)?.let(::showFloodReportDetails)
        }
        googleMap.setOnCircleClickListener { circle ->
            if (circle.id == floodReferenceCircle?.id) {
                floodReferenceReport?.let(::showFloodReferenceDetails)
            } else {
                permanentZoneByCircleId[circle.id]?.let(::showPermanentZoneDetails)
            }
        }
        renderReportMap()
    }

    private fun fetchGpsAltitude() {
        if (ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }

        binding.textViewElevation.setText(R.string.reading_gps_elevation)
        enableLocationLayer()
        locationRequest?.cancel()
        pendingCenter = null
        val token = CancellationTokenSource()
        locationRequest = token
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setDurationMillis(15_000L)
            .build()
        LocationServices.getFusedLocationProviderClient(requireActivity())
            .getCurrentLocation(request, token.token)
            .addOnCompleteListener { result ->
                if (locationRequest !== token) return@addOnCompleteListener
                locationRequest = null
                showDeviceLocation(if (result.isSuccessful) result.result else null)
            }
    }

    private fun enableLocationLayer() {
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            readyMap?.isMyLocationEnabled = true
        } catch (error: SecurityException) {
            Log.w("GpsAltitude", "Location permission changed", error)
        }
    }

    private fun showDeviceLocation(location: android.location.Location?) {
        val b = _binding ?: return
        // A valid horizontal fix does not require an altitude reading.
        if (location != null) {
            val point = LatLng(location.latitude, location.longitude)
            val map = readyMap
            if (map == null) pendingCenter = point
            else map.moveCamera(CameraUpdateFactory.newLatLngZoom(point, AppLocation.DEFAULT_ZOOM))
        }
        if (location?.hasAltitude() != true) {
            b.textViewElevation.setText(R.string.gps_elevation_unavailable)
            return
        }
        val accuracy = if (location.hasVerticalAccuracy()) {
            " ±%.0f m".format(Locale.getDefault(), location.verticalAccuracyMeters)
        } else ""
        b.textViewElevation.text = getString(R.string.gps_elevation_format, location.altitude, accuracy)
    }

    private fun observeConnectivity() {
        val manager = requireContext().getSystemService(ConnectivityManager::class.java) ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                callbackFlow {
                    fun publish() {
                        val caps = manager.getNetworkCapabilities(manager.activeNetwork)
                        trySend(caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true)
                    }
                    val callback = object : ConnectivityManager.NetworkCallback() {
                        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = publish()
                        override fun onLost(network: Network) = publish()
                    }
                    manager.registerDefaultNetworkCallback(callback)
                    publish()
                    awaitClose { manager.unregisterNetworkCallback(callback) }
                }.distinctUntilChanged().collect { connected ->
                    val reconnect = offline && connected
                    offline = !connected
                    renderNotice()
                    if (reconnect) {
                        refreshJob?.join()
                        if (isResumed) refreshData(manual = true)
                    }
                }
            }
        }
    }

    private fun setFailure(source: Int, failed: Boolean) {
        if (failed) unavailable.add(source) else unavailable.remove(source)
        renderNotice()
    }

    private fun renderNotice() {
        val b = _binding ?: return
        val message = when {
            offline -> listOfNotNull(getString(R.string.home_offline), ResidentTools.snapshot(requireContext())).joinToString("\n")
            unavailable.isNotEmpty() -> getString(R.string.home_partial,
                unavailable.joinToString { getString(it) })
            else -> null
        }
        b.homeNoticeText.text = message
        b.homeNotice.visibility = if (message == null) View.GONE else View.VISIBLE
    }

    private fun refreshData(manual: Boolean = false) {
        if (manual) {
            binding.homeSwipe.isRefreshing = true
            alertModel.refreshAlerts()
        }
        if (refreshJob?.isActive == true) return
        val view = binding
        refreshJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                currentOverlay?.clearTileCache()
                joinAll(refreshReports(), fetchPermanentFloodZones(true),
                    fetchWeatherData(AppLocation.LAT, AppLocation.LNG))
            } finally {
                if (_binding === view) view.homeSwipe.isRefreshing = false
            }
        }
    }

    private suspend fun <T : Any> dashboardRead(block: suspend () -> T): T {
        // A queued refresh can otherwise wait for multiple HTTP timeouts in
        // airplane mode. Check again on each retry; reconnect triggers a new read.
        val manager = requireContext().getSystemService(ConnectivityManager::class.java)
        if (manager != null && manager.activeNetwork == null) {
            // Let the current UI callback finish before reporting the failed read.
            kotlinx.coroutines.yield()
            throw java.net.UnknownHostException("No active network")
        }
        return withTimeoutOrNull(15_000L) { block() }
            ?: throw java.net.SocketTimeoutException("Dashboard refresh timed out")
    }

    private fun fetchWeatherData(lat: Double, lon: Double): Job =
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val response = dashboardRead { weatherApi.getWeather(lat, lon, apiKey) }
                setFailure(R.string.home_sync_weather, false)
                _binding?.let { b ->
                    b.textViewTemp.text = getString(
                        R.string.temperature_celsius_format,
                        response.main.temp.toInt()
                    )
                    b.textViewCondition.text = response.weather.firstOrNull()?.main ?: "--"
                    b.textViewHumidity.text = getString(
                        R.string.humidity_format,
                        response.main.humidity
                    )
                    val windKph = response.wind.speed * METERS_PER_SECOND_TO_KPH
                    b.textViewWindSpeed.text = NumberFormat.getIntegerInstance().format(windKph.toInt())

                    val rainVal = response.rain?.oneHour ?: 0.0
                    latestRainfallMm = rainVal
                    // Keep one decimal place so light rain such as 0.8 mm is not shown as zero.
                    b.textViewRainfall.text = String.format(Locale.getDefault(), "%.1f", rainVal)

                    val temp = response.main.temp
                    val condition = response.weather.firstOrNull()?.main ?: ""

                    when {
                        temp >= 32 -> {
                            b.imageViewWeatherIcon.setImageResource(R.drawable.ic_sun)
                        }
                        condition.contains("Rain", true) -> {
                            b.imageViewWeatherIcon.setImageResource(R.drawable.ic_rain)
                        }
                        condition.contains("Cloud", true) -> {
                            b.imageViewWeatherIcon.setImageResource(R.drawable.ic_cloud)
                        }
                        condition.contains("Clear", true) -> {
                            b.imageViewWeatherIcon.setImageResource(R.drawable.ic_sun)
                        }
                        else -> {
                            b.imageViewWeatherIcon.setImageResource(R.drawable.ic_sun)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setFailure(R.string.home_sync_weather, true)
                // Network exceptions can include the weather request URL and API key.
                if (!offline) Log.w("WeatherAPI", "Weather refresh failed: ${e.javaClass.simpleName}")
                _binding?.let { b ->
                    b.textViewCondition.setText(R.string.weather_unavailable)
                    b.textViewTemp.setText(R.string.temperature_unavailable)
                    b.textViewHumidity.setText(R.string.humidity_unavailable)
                    b.textViewRainfall.setText(R.string.value_unavailable)
                    b.textViewWindSpeed.setText(R.string.value_unavailable)
                }
            }
        }

    // Coalesce realtime events, but always read once more if an event arrives during a read.
    private fun refreshReports(): Job {
        reportJob?.takeIf { it.isActive }?.let {
            reportPending = true
            return it
        }
        return viewLifecycleOwner.lifecycleScope.launch {
            do {
                reportPending = false
                val reports = try {
                    dashboardRead {
                        FloodRepository.homeReports(true, System.currentTimeMillis() - FloodRiskSelector.WINDOW_MS)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    setFailure(R.string.home_sync_reports, true)
                    if (activeReportsForZones.isEmpty()) showRiskUnavailable()
                    continue
                }
                setFailure(R.string.home_sync_reports, false)
                applyReports(reports)
                ResidentTools.saveSnapshot(requireContext(), activeReportsForZones.size)
                updateLastUpdated()
            } while (reportPending)
        }.also { reportJob = it }
    }

    private fun showRiskUnavailable() {
        val b = _binding ?: return
        b.textViewRiskLevel.setText(R.string.data_unavailable)
        b.textViewRiskArea.text = serviceArea
        b.textRiskTime.visibility = View.GONE
        b.textRiskNote.visibility = View.GONE
        b.textViewStreetStatus.visibility = View.GONE
        b.progressBarRisk.progress = 0
    }

    private fun applyReports(reports: List<FloodReport>) {
        riskExpiry?.cancel()
        val now = System.currentTimeMillis()
        val snapshot = FloodRiskSelector.window(reports, now)
        activeReportsForZones = snapshot.reports
        if (snapshot.reports.isEmpty() && R.string.home_sync_reports in unavailable) {
            showRiskUnavailable()
        } else {
            updateRiskCard(snapshot.reports)
        }
        renderReportMap()
        // One timer keeps markers, reference circles and risk in the same 24-hour window.
        snapshot.nextExpiry?.let { end ->
            riskExpiry = viewLifecycleOwner.lifecycleScope.launch {
                kotlinx.coroutines.delay((end - System.currentTimeMillis()).coerceAtLeast(1L))
                applyReports(activeReportsForZones)
            }
        }
    }

    private fun renderReportMap() {
        if (readyMap == null) return
        // Do not call GoogleMap.clear() here. It also removes the active
        // weather TileOverlay, which made the map layer disappear as soon
        // as the asynchronous report request completed.
        floodReportMarkers.forEach { it.remove() }
        floodReportMarkers.clear()
        activeReportsForZones.forEach { report ->
            val timestamp = report.createdAt?.let { formatReportDate(it) } ?: ""
            val details = getString(
                R.string.map_report_marker_preview,
                report.floodLevel ?: getString(R.string.value_not_available),
                report.passability ?: getString(R.string.status_unknown),
                timestamp
            )

            val marker = googleMap.addMarker(
                MarkerOptions()
                    .position(LatLng(report.latitude, report.longitude))
                    .title(getString(R.string.verified_flood_report))
                    .snippet(details)
                    .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED))
            )
            marker?.tag = report
            marker?.let(floodReportMarkers::add)
        }
        renderFloodReference(activeReportsForZones)
        renderPermanentFloodZones()
    }

    private fun renderAlerts(state: ActiveAlerts) {
        val b = _binding ?: return
        setFailure(R.string.home_sync_alerts, state.error != null)
        val featured = state.priorityAlert
        // The dialog is a snapshot. Never leave an obsolete advisory over a new one.
        if (featured != featuredAlert) {
            alertDetails?.dismiss()
            featuredAlert = featured
        }
        b.textViewAlertDetails.visibility = if (featured != null) View.VISIBLE else View.GONE
        if (state.loading || state.error != null) {
            b.textViewActiveAlerts.setText(R.string.value_unavailable)
            b.textViewEvacStatus.setText(R.string.status_unknown)
            b.textViewEvacStatus.setTextColor(Color.GRAY)
            b.textViewAlertTitle.setText(
                if (state.loading) R.string.fragment_home_text_2 else R.string.alerts_unavailable
            )
            b.textViewAlertDesc.text = if (state.loading) "" else getString(R.string.check_connection_try_again)
            b.textViewAlertUpdated.text = ""
            return
        }

        val alerts = state.alerts
        b.textViewActiveAlerts.text = String.format(Locale.getDefault(), "%02d", alerts.size)
        updateEvacuationStatus(featured?.severity)
        if (featured != null) {
            b.textViewAlertTitle.text = featured.title
            b.textViewAlertDesc.text = featured.message
            b.textViewAlertUpdated.text = formatRelativeTime(featured.createdAt)
        } else {
            b.textViewAlertTitle.setText(R.string.no_active_alerts)
            b.textViewAlertDesc.setText(R.string.no_barangay_alerts)
            b.textViewAlertUpdated.text = ""
        }
    }

    private fun updateEvacuationStatus(severity: AlertSeverity?) {
        val (status, color) = when (severity) {
            AlertSeverity.CRITICAL -> "EVACUATE" to "#DC2626"
            AlertSeverity.WARNING -> "READY" to "#EA580C"
            AlertSeverity.WATCH -> "STANDBY" to "#D97706"
            AlertSeverity.ADVISORY -> "MONITOR" to "#0284C7"
            null -> getString(R.string.value_unavailable) to "#6B7280"
        }
        _binding?.textViewEvacStatus?.apply {
            text = status
            setTextColor(color.toColorInt())
        }
    }

    private fun updateRiskCard(reports: List<FloodReport>) {
        val b = _binding ?: return
        val reading = FloodRiskSelector.select(reports, System.currentTimeMillis())
        val level = reading?.severity ?: 0
        val (label, color) = when (level) {
            4 -> R.string.risk_critical to R.color.alerts_warning
            3 -> R.string.risk_high to R.color.alerts_warning
            2 -> R.string.risk_moderate to R.color.alerts_watch
            1 -> R.string.risk_low to R.color.home_dash_accent
            else -> (if (reading == null) R.string.risk_none else R.string.risk_unknown) to R.color.home_dash_muted
        }
        val tint = requireContext().getColor(color)
        b.textViewRiskLevel.setText(label)
        b.textViewStreetStatus.visibility = if (level == 0) View.GONE else View.VISIBLE
        b.textViewStreetStatus.text = getString(R.string.risk_level_number, level)
        b.textViewStreetStatus.setTextColor(tint)
        b.progressBarRisk.progress = level * 25
        b.progressBarRisk.progressTintList = ColorStateList.valueOf(tint)
        b.textRiskNote.visibility = View.VISIBLE
        b.textRiskNote.setText(if (reading == null) R.string.risk_missing else R.string.risk_note)
        b.textRiskTime.visibility = if (reading == null) View.GONE else View.VISIBLE
        if (reading == null) {
            b.textViewRiskArea.text = serviceArea
            return
        }
        b.textViewRiskArea.text = reading.location?.let { getString(R.string.risk_area, it) }
            ?: getString(R.string.risk_no_location)
        b.textRiskTime.text = getString(R.string.risk_time, reading.timestamp)
    }

    private fun formatRelativeTime(dateStr: String?): String {
        if (dateStr == null) return ""
        return try {
            val alertTime = parseTimestampMillis(dateStr) ?: return ""
            val now = System.currentTimeMillis()
            val diffMs = (now - alertTime).coerceAtLeast(0)

            val minutes = diffMs / 60_000
            val hours   = diffMs / 3_600_000
            val days    = diffMs / 86_400_000

            when {
                minutes < 1  -> "Updated just now"
                minutes < 60 -> "Updated ${minutes} min ago"
                hours   < 24 -> "Updated ${hours} hr ago"
                else         -> "Updated ${days} day${if (days > 1) "s" else ""} ago"
            }
        } catch (e: Exception) {
            ""
        }
    }

    private fun addWeatherOverlay(layer: String) {
        currentLayer = layer
        currentOverlay?.remove()
        val tileProvider = object : UrlTileProvider(256, 256) {
            override fun getTileUrl(x: Int, y: Int, zoom: Int): URL? {
                return try { URL("https://tile.openweathermap.org/map/$layer/$zoom/$x/$y.png?appid=$apiKey") }
                catch (e: Exception) { null }
            }
        }
        currentOverlay = googleMap.addTileOverlay(
            TileOverlayOptions()
                .tileProvider(tileProvider)
                .visible(true)
                .fadeIn(true)
                .zIndex(10f)
                .transparency(0.05f)
        )
    }

    private fun fetchPermanentFloodZones(forceRefresh: Boolean): Job =
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                latestPermanentZones = dashboardRead { FloodRepository.permanentFloodZones(forceRefresh) }
                setFailure(R.string.home_sync_zones, false)
                renderPermanentFloodZones()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setFailure(R.string.home_sync_zones, true)
                Log.w("FloodWatch", "Permanent flood zones unavailable", error)
            }
        }

    private fun switchWeatherLayer(layer: String) {
        if (readyMap == null) return
        addWeatherOverlay(layer)
        updateWeatherLayerButtons(layer)
    }

    private fun updateWeatherLayerButtons(layer: String) {
        val inactive = ColorStateList.valueOf("#475569".toColorInt())
        binding.buttonRainLayer.backgroundTintList = inactive
        binding.buttonTempLayer.backgroundTintList = inactive
        binding.buttonCloudLayer.backgroundTintList = inactive

        val selectedButton = when (layer) {
            "precipitation_new" -> binding.buttonRainLayer
            "temp_new" -> binding.buttonTempLayer
            else -> binding.buttonCloudLayer
        }
        val selectedColor = when (layer) {
            "precipitation_new" -> "#2563EB"
            "temp_new" -> "#EF4444"
            else -> "#6B7280"
        }
        selectedButton.backgroundTintList =
            ColorStateList.valueOf(selectedColor.toColorInt())
    }

    private fun updateLastUpdated() {
        val sdf = SimpleDateFormat("MMM d, h:mm a 'PHT'", Locale.ENGLISH).apply {
            timeZone = java.util.TimeZone.getTimeZone("Asia/Manila")
        }
        _binding?.textLastUpdated?.text = getString(R.string.home_reports_sync, sdf.format(Date()))
    }

    private fun formatReportDate(dateStr: String): String {
        val timestamp = parseTimestampMillis(dateStr) ?: return ""
        return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestamp))
    }

    private fun parseTimestampMillis(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        return try {
            OffsetDateTime.parse(value).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            try {
                Instant.parse(value).toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }

    private fun showAlertDetails() {
        val alert = featuredAlert ?: return
        if (alertDetails?.isShowing == true) return
        alertDetails = MaterialAlertDialogBuilder(
            requireContext(),
            R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
        )
            .setTitle(alert.title)
            .setMessage(alert.message)
            .setPositiveButton("OK", null)
            .setOnDismissListener { if (alertDetails === it) alertDetails = null }
            .show()
    }

    private fun showRiskDetails() {
        val b = _binding ?: return
        MaterialAlertDialogBuilder(
            requireContext(),
            R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
        )
            .setTitle(b.textViewRiskLevel.text)
            .setMessage(
                listOfNotNull(
                    b.textViewRiskArea.text,
                    b.textRiskTime.text.takeIf { b.textRiskTime.isVisible },
                    b.textRiskNote.text.takeIf { b.textRiskNote.isVisible },
                    getString(R.string.risk_method),
                    getString(R.string.res_legend) + "\n" + getString(R.string.res_levels)
                ).joinToString("\n\n")
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showFloodReportDetails(report: FloodReport) {
        val content = layoutInflater.inflate(R.layout.dialog_flood_report_details, null)
        val image = content.findViewById<ImageView>(R.id.reportDetailsImage)
        val level = report.floodLevel?.uppercase(Locale.getDefault())
            ?: getString(R.string.value_not_available)
        val severity = report.severity ?: when (level) {
            "CRITICAL" -> 4
            "HIGH" -> 3
            "MODERATE", "MEDIUM" -> 2
            "LOW" -> 1
            else -> 0
        }

        content.findViewById<TextView>(R.id.reportDetailsLevel).text = getString(
            R.string.report_details_level_severity,
            level,
            severity
        )
        content.findViewById<TextView>(R.id.reportDetailsAddress).text =
            report.address?.takeIf { it.isNotBlank() } ?: getString(R.string.address_unavailable)
        content.findViewById<TextView>(R.id.reportDetailsPassability).text = getString(
            R.string.report_details_passability,
            report.passability?.takeIf { it.isNotBlank() } ?: getString(R.string.status_unknown)
        )
        content.findViewById<TextView>(R.id.reportDetailsDepth).apply {
            val estimatedDepth = report.wheelEstimatedDepthCm
            visibility = if (estimatedDepth != null) View.VISIBLE else View.GONE
            if (estimatedDepth != null) {
                text = listOfNotNull(getString(R.string.report_details_estimated_depth, estimatedDepth),
                    report.wheelCount?.let { getString(R.string.res_wheels, it) }).joinToString("\n")
            }
        }
        content.findViewById<TextView>(R.id.reportDetailsDescription).apply {
            val details = report.description?.takeIf { it.isNotBlank() }
            visibility = if (details != null) View.VISIBLE else View.GONE
            text = details.orEmpty()
        }
        content.findViewById<TextView>(R.id.reportDetailsCoordinates).text = getString(
            R.string.report_details_coordinates,
            report.latitude,
            report.longitude
        )
        content.findViewById<TextView>(R.id.reportDetailsDate).text = getString(
            R.string.report_details_reported,
            report.createdAt?.let(ReportTimestampFormatter::format)
                ?: getString(R.string.value_not_available)
        )

        // The dashboard shows the clean capture. My Reports continues using
        // imageUrl, which is the evidence copy with the location/time overlay.
        val imageUrl = report.originalImageUrl?.takeIf { it.isNotBlank() }
            ?: report.imageUrl?.takeIf { it.isNotBlank() }
        image.visibility = if (imageUrl != null) View.VISIBLE else View.GONE
        if (imageUrl != null) {
            image.contentDescription = getString(R.string.res_zoom)
            image.setOnClickListener { ReportPhoto.open(image, imageUrl) }
            ResidentImage.load(image, imageUrl) { override(1200, 900).centerCrop() }
        }

        MaterialAlertDialogBuilder(
            requireContext(),
            R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
        )
            .setTitle(R.string.verified_flood_report)
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun renderFloodReference(reports: List<FloodReport>) {
        floodReferenceCircle?.remove()
        floodReferenceCircle = null
        floodReferenceReport = null

        val candidates = reports
            .filter { it.latitude != 0.0 || it.longitude != 0.0 }
            .map { report ->
                val severity = reportSeverity(report)
                FloodReferenceCandidate(
                    value = report,
                    severity = severity,
                    depthCentimeters = report.wheelEstimatedDepthCm
                        ?: FloodReferenceSelector.depthForRange(
                            report.floodDepthRange ?: extractDepthRange(report.description),
                            severity
                        ),
                    elevationMeters = reportElevation(report)
                )
            }
        val reference = FloodReferenceSelector.select(candidates) ?: return
        floodReferenceReport = reference
        val severity = reportSeverity(reference)
        floodReferenceCircle = googleMap.addCircle(
            CircleOptions()
                .center(LatLng(reference.latitude, reference.longitude))
                .radius(180.0 + severity * 45.0)
                .strokeColor(Color.argb(235, 153, 27, 27))
                .strokeWidth(4f)
                .fillColor(Color.argb(90, 239, 68, 68))
                .clickable(true)
                .zIndex(20f)
        )
    }

    private fun renderPermanentFloodZones() {
        if (readyMap == null) return
        permanentZoneCircles.forEach(Circle::remove)
        permanentZoneCircles.clear()
        permanentZoneByCircleId.clear()

        val lowestElevationZoneId =
            PermanentFloodZoneResolver.lowestElevationZoneId(latestPermanentZones)
        latestPermanentZones.forEach { zone ->
            val state = PermanentFloodZoneResolver.displayState(zone, activeReportsForZones)
            val style = when (state) {
                PermanentZoneDisplayState.LOW_HAZARD ->
                    ZoneStyle(Color.argb(235, 250, 204, 21), Color.argb(45, 250, 204, 21))
                PermanentZoneDisplayState.MEDIUM_HAZARD ->
                    ZoneStyle(Color.argb(245, 249, 115, 22), Color.argb(75, 249, 115, 22))
                PermanentZoneDisplayState.HIGH_HAZARD ->
                    ZoneStyle(Color.argb(245, 239, 68, 68), Color.argb(90, 239, 68, 68))
                PermanentZoneDisplayState.DEEP_VERIFIED ->
                    ZoneStyle(Color.argb(255, 127, 29, 29), Color.argb(120, 127, 29, 29))
            }
            val circle = googleMap.addCircle(
                CircleOptions()
                    .center(LatLng(zone.latitude, zone.longitude))
                    .radius(zone.radiusMeters.toDouble())
                    .strokeColor(style.strokeColor)
                    .strokeWidth(
                        if (
                            state == PermanentZoneDisplayState.DEEP_VERIFIED ||
                            zone.id == lowestElevationZoneId
                        ) 6f else 4f
                    )
                    .fillColor(style.fillColor)
                    .clickable(true)
                    .zIndex(12f)
            )
            permanentZoneCircles += circle
            permanentZoneByCircleId[circle.id] = zone
        }
    }

    private fun showPermanentZoneDetails(zone: PermanentFloodZone) {
        val state = PermanentFloodZoneResolver.displayState(zone, activeReportsForZones)
        val displayStatus = when (state) {
            PermanentZoneDisplayState.LOW_HAZARD -> "LOW FLOOD HAZARD"
            PermanentZoneDisplayState.MEDIUM_HAZARD -> "MEDIUM FLOOD HAZARD"
            PermanentZoneDisplayState.HIGH_HAZARD -> "HIGH FLOOD HAZARD"
            PermanentZoneDisplayState.DEEP_VERIFIED -> "DEEP VERIFIED FLOOD"
        }
        val elevation = zone.elevationMeters?.let {
            String.format(Locale.getDefault(), "%.1f m (approximate terrain DEM)", it)
        } ?: getString(R.string.value_not_available)
        val isLowest = zone.id ==
            PermanentFloodZoneResolver.lowestElevationZoneId(latestPermanentZones)
        val elevationRank = if (isLowest) {
            "\nLowest elevation among the listed permanent zones: YES"
        } else {
            ""
        }

        MaterialAlertDialogBuilder(
            requireContext(),
            R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
        )
            .setTitle(zone.name)
            .setMessage(
                    "Nearest street: ${zone.nearestStreet}\n" +
                    "NOAH baseline: ${zone.noahHazardLevel}\n" +
                    "Elevation reference: $elevation$elevationRank\n" +
                    "Map status: $displayStatus\n\n" +
                    "This permanent color is based on the NOAH flood-hazard baseline. " +
                    "A nearby deep verified report temporarily overrides it to dark red."
            )
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showFloodReferenceDetails(report: FloodReport) {
        val severity = reportSeverity(report)
        val depth = report.wheelEstimatedDepthCm?.let {
            getString(R.string.flood_reference_exact_depth, it)
        } ?: report.floodDepthRange
            ?: extractDepthRange(report.description)
            ?: report.floodLevel
            ?: getString(R.string.value_not_available)
        val elevation = reportElevation(report)?.let {
            getString(
                R.string.flood_reference_elevation_value,
                it,
                report.elevationSource?.replace('_', ' ').orEmpty()
            )
        } ?: getString(R.string.flood_reference_elevation_unavailable)

        MaterialAlertDialogBuilder(
            requireContext(),
            R.style.ThemeOverlay_FloodWatch_MaterialAlertDialog
        )
            .setTitle(R.string.flood_reference_title)
            .setMessage(
                getString(
                    R.string.flood_reference_details,
                    report.floodLevel ?: getString(R.string.value_not_available),
                    severity,
                    depth,
                    elevation
                )
            )
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun reportSeverity(report: FloodReport): Int = report.severity ?: when (
        report.floodLevel?.uppercase()
    ) {
        "CRITICAL" -> 4
        "HIGH" -> 3
        "MODERATE", "MEDIUM" -> 2
        else -> 1
    }

    private fun extractDepthRange(description: String?): String? = description
        ?.let { DEPTH_RANGE_REGEX.find(it)?.groupValues?.getOrNull(1) }

    private fun reportElevation(report: FloodReport): Double? = report.elevationMeters
        ?: report.description?.let {
            ELEVATION_REGEX.find(it)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        }

    private fun observeReportChanges() {
        viewLifecycleOwner.lifecycleScope.launchResidentChannel("dashboard-report-markers") { channel ->
            val inserts = channel
                .postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
                    table = "flood_reports"
                }.map { Unit }
            val updates = channel
                .postgresChangeFlow<PostgresAction.Update>(schema = "public") {
                    table = "flood_reports"
                }.map { Unit }
            val deletes = channel
                .postgresChangeFlow<PostgresAction.Delete>(schema = "public") {
                    table = "flood_reports"
                }.map { Unit }
            channel.subscribe()
            merge(inserts, updates, deletes).collect {
                FloodRepository.invalidate()
                if (_binding != null && viewLifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    refreshReports()
                }
            }
        }
    }

    private fun startAutoRefresh() {
        handler.removeCallbacks(refreshRunnable)
        if (_binding != null) {
            handler.postDelayed(refreshRunnable, refreshInterval)
        }
    }

    override fun onStart() {
        super.onStart()
        _binding?.mapView?.onStart()
    }

    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
        refreshData()
        startAutoRefresh()
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        _binding?.mapView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        alertDetails?.dismiss()
        alertDetails = null
        _binding?.mapView?.onStop()
        super.onStop()
    }

    override fun onDestroyView() {
        featuredAlert = null
        handler.removeCallbacks(refreshRunnable)
        floodReportMarkers.clear()
        permanentZoneCircles.clear()
        permanentZoneByCircleId.clear()
        latestPermanentZones = emptyList()
        activeReportsForZones = emptyList()
        locationRequest?.cancel()
        locationRequest = null
        pendingCenter = null
        readyMap = null
        currentOverlay = null
        refreshJob = null
        reportJob = null
        reportPending = false
        offline = false
        unavailable.clear()
        riskExpiry?.cancel()
        riskExpiry = null
        floodReferenceCircle = null
        floodReferenceReport = null
        _binding?.mapView?.onDestroy()
        _binding = null
        super.onDestroyView()
    }
    override fun onLowMemory() {
        super.onLowMemory()
        _binding?.mapView?.onLowMemory()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        _binding?.mapView?.onSaveInstanceState(outState)
    }


    private data class ZoneStyle(val strokeColor: Int, val fillColor: Int)

    companion object {
        private const val METERS_PER_SECOND_TO_KPH = 3.6
        private val DEPTH_RANGE_REGEX =
            Regex("Flood depth:\\s*([0-9]+(?:-[0-9]+|\\+)\\s*cm)", RegexOption.IGNORE_CASE)
        private val ELEVATION_REGEX =
            Regex("Elevation:\\s*(-?[0-9]+(?:\\.[0-9]+)?)\\s*m", RegexOption.IGNORE_CASE)
    }
}
