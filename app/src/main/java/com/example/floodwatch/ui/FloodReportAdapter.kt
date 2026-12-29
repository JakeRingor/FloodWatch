package com.example.floodwatch.ui

import com.example.floodwatch.data.FloodReport
import com.example.floodwatch.R
import com.example.floodwatch.util.ReportTimestampFormatter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.LayoutRes
import androidx.core.graphics.toColorInt
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import com.google.android.material.button.MaterialButton

class FloodReportAdapter(
    @LayoutRes private val itemLayout: Int = R.layout.item_flood_report,
    private val onWithdraw: ((FloodReport) -> Unit)? = null
) : ListAdapter<FloodReport, FloodReportAdapter.ViewHolder>(REPORT_DIFF) {

    private val levelFormat = if (itemLayout == R.layout.item_verified_report || itemLayout == R.layout.item_flood_report) {
        R.string.alerts_level_summary
    } else {
        R.string.flood_level_passability_format
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val textSeverity: TextView = view.findViewById(R.id.textSeverity)
        val textStatus: TextView = view.findViewById(R.id.textStatus)
        val textDate: TextView = view.findViewById(R.id.textDate)
        val textFloodLevel: TextView = view.findViewById(R.id.textFloodLevel)
        val textAddress: TextView = view.findViewById(R.id.textAddress)
        val textDescription: TextView = view.findViewById(R.id.textDescription)
        val imageReport: ImageView = view.findViewById(R.id.imageReport)
        val buttonWithdraw: MaterialButton = view.findViewById(R.id.buttonWithdrawReport)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(itemLayout, parent, false)
        return ViewHolder(view).also {
            if (itemLayout == R.layout.item_flood_report) it.imageReport.clipToOutline = true
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val report = getItem(position)

        holder.textSeverity.text = holder.itemView.context.getString(
            R.string.severity_format,
            report.severity ?: "N/A"
        )
        val status = report.status.uppercase()
        if (itemLayout == R.layout.item_flood_report) {
            val tint = holder.itemView.context.getColor(when (status) {
                "VERIFIED" -> R.color.alerts_advisory
                "PENDING" -> R.color.alerts_watch
                "INVALID_IMAGE", "INVALID_INFORMATION", "DISMISSED" -> R.color.alerts_warning
                else -> R.color.home_dash_muted
            })
            holder.textStatus.text = status.replace('_', ' ')
            holder.textStatus.setTextColor(tint)
            holder.textStatus.backgroundTintList = android.content.res.ColorStateList.valueOf(
                androidx.core.graphics.ColorUtils.setAlphaComponent(tint, 32)
            )
        } else {
            holder.textStatus.text = status
            holder.textStatus.setTextColor(when (status) {
                "VERIFIED" -> "#15803D".toColorInt()
                "DISMISSED", "INVALID_IMAGE", "INVALID_INFORMATION", "WITHDRAWN" ->
                    "#B91C1C".toColorInt()
                else -> "#B45309".toColorInt()
            })
        }
        holder.textDate.text = report.createdAt?.let { formatDate(it) } ?: ""
        
        // [CnS] Requirement: Combined Parameter and Passability without changing UI design
        val levelInfo = report.floodLevel ?: "N/A"
        val passInfo = report.passability ?: "Unknown"
        holder.textFloodLevel.text = holder.itemView.context.getString(
            levelFormat,
            levelInfo,
            passInfo
        )
        
        holder.textAddress.text = report.address ?: "No address"
        holder.textDescription.text = report.description ?: "No description"

        // Community viewers can read the original, not the owner's evidence overlay.
        val photo = if (itemLayout == R.layout.item_verified_report) {
            report.originalImageUrl?.takeIf { it.isNotBlank() } ?: report.imageUrl
        } else report.imageUrl
        if (!photo.isNullOrBlank()) {
            holder.imageReport.visibility = View.VISIBLE
            holder.imageReport.contentDescription = holder.itemView.context.getString(R.string.res_zoom)
            holder.imageReport.setOnClickListener { ReportPhoto.open(it, photo) }
            val kind = if (itemLayout == R.layout.item_verified_report) {
                ResidentThumbnails.Kind.VERIFIED_REPORT
            } else {
                ResidentThumbnails.Kind.MY_REPORT
            }
            // Decode to the measured card, not a 1024 x 768 bitmap for an 88dp thumbnail.
            ResidentImage.load(holder.imageReport, photo, thumbnail = kind) { centerCrop() }
        } else {
            ResidentImage.clear(holder.imageReport)
            holder.imageReport.visibility = View.GONE
            holder.imageReport.setOnClickListener(null)
        }

        val canWithdraw = report.id != null &&
            report.status.equals("PENDING", ignoreCase = true) &&
            onWithdraw != null
        holder.buttonWithdraw.visibility = if (canWithdraw) View.VISIBLE else View.GONE
        holder.buttonWithdraw.setOnClickListener {
            if (canWithdraw) onWithdraw.invoke(report)
        }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        ResidentImage.clear(holder.imageReport)
        holder.imageReport.setOnClickListener(null)
        super.onViewRecycled(holder)
    }

    private fun formatDate(dateStr: String): String {
        return ReportTimestampFormatter.format(dateStr)
    }

    companion object {
        private val REPORT_DIFF = object : DiffUtil.ItemCallback<FloodReport>() {
            override fun areItemsTheSame(oldItem: FloodReport, newItem: FloodReport): Boolean =
                oldItem.id != null && oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: FloodReport, newItem: FloodReport): Boolean =
                oldItem == newItem
        }
    }
}
