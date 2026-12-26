package com.example.floodwatch.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.floodwatch.R
import com.example.floodwatch.data.AlertSeverity
import com.example.floodwatch.data.FloodAlert
import com.example.floodwatch.util.UiError
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch

class AlertsFragment : Fragment() {
    private lateinit var recyclerViewReports: RecyclerView
    private lateinit var textViewEmptyReports: TextView
    private lateinit var textViewEmptyAlerts: TextView
    private lateinit var layoutAlerts: LinearLayout
    private lateinit var loadingView: ProgressBar
    private lateinit var retryButton: MaterialButton
    private lateinit var reportAdapter: FloodReportAdapter
    private lateinit var viewModel: AlertsViewModel
    private var lastShownError: UiError? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_alerts, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        recyclerViewReports = view.findViewById(R.id.recyclerViewReports)
        textViewEmptyReports = view.findViewById(R.id.textViewEmptyReports)
        textViewEmptyAlerts = view.findViewById(R.id.textViewEmptyAlerts)
        layoutAlerts = view.findViewById(R.id.layoutAlerts)
        loadingView = view.findViewById(R.id.alertsLoading)
        retryButton = view.findViewById(R.id.alertsRetry)

        reportAdapter = FloodReportAdapter(itemLayout = R.layout.item_verified_report)
        recyclerViewReports.layoutManager = LinearLayoutManager(requireContext())
        recyclerViewReports.isNestedScrollingEnabled = false
        recyclerViewReports.adapter = reportAdapter

        viewModel = ViewModelProvider(requireActivity())[AlertsViewModel::class.java]
        retryButton.setOnClickListener { viewModel.refresh(forceRefresh = true) }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.refresh()
                viewModel.state.collect(::renderState)
            }
        }
    }

    private fun renderState(state: AlertsUiState) {
        loadingView.visibility = if (state.loading) View.VISIBLE else View.GONE
        retryButton.visibility = if (state.error != null) View.VISIBLE else View.GONE

        textViewEmptyAlerts.setText(
            if (state.alertsUnavailable) R.string.alerts_unavailable else R.string.alerts_empty_feed
        )
        textViewEmptyAlerts.visibility =
            if (state.alertsUnavailable || (!state.loading && state.alerts.isEmpty())) View.VISIBLE else View.GONE
        layoutAlerts.visibility = if (state.alerts.isEmpty()) View.GONE else View.VISIBLE
        layoutAlerts.removeAllViews()
        state.alerts.forEach(::addAlertCard)

        val notice = state.reportsNotice
        if (notice != null) textViewEmptyReports.setText(notice)
        textViewEmptyReports.visibility = if (notice != null) View.VISIBLE else View.GONE
        recyclerViewReports.visibility = if (state.reports.isEmpty()) View.GONE else View.VISIBLE
        reportAdapter.submitList(state.reports)

        if (state.error != null && state.error != lastShownError) {
            Toast.makeText(requireContext(), errorMessage(state.error), Toast.LENGTH_LONG).show()
        }
        lastShownError = state.error
    }

    private fun errorMessage(error: UiError): Int = when (error) {
        UiError.OFFLINE -> R.string.error_offline
        UiError.TIMEOUT -> R.string.error_timeout
        UiError.UNAUTHORIZED -> R.string.error_session_expired
        UiError.SERVER -> R.string.error_server
        UiError.UNKNOWN -> R.string.error_generic_retry
    }

    private fun addAlertCard(alert: FloodAlert) {
        val card = layoutInflater.inflate(R.layout.item_active_alert, layoutAlerts, false)
        val severityColor = when (alert.severity) {
            AlertSeverity.ADVISORY -> R.color.alerts_advisory
            AlertSeverity.WATCH -> R.color.alerts_watch
            AlertSeverity.WARNING -> R.color.alerts_warning
            AlertSeverity.CRITICAL -> R.color.alerts_critical
        }
        val tint = card.context.getColor(severityColor)
        card.findViewById<TextView>(R.id.alertSeverity).apply {
            text = alert.severity.name
            setTextColor(tint)
            backgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(tint, 30))
        }
        card.findViewById<View>(R.id.alertStripe).backgroundTintList = ColorStateList.valueOf(tint)
        card.findViewById<TextView>(R.id.alertTitle).text = alert.title
        card.findViewById<TextView>(R.id.alertMessage).text = alert.message
        layoutAlerts.addView(card)
    }
}
