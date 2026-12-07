package rocks.urzahil.cadence.ui.util

import android.content.Context
import android.text.format.DateUtils
import java.util.Locale
import java.util.concurrent.TimeUnit

object FormatUtils {
    fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "0:00"
        val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(ms)
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun formatTotalDuration(ms: Long): String {
        if (ms <= 0L) return "0m"
        val totalMinutes = TimeUnit.MILLISECONDS.toMinutes(ms)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            totalMinutes > 0 -> "${totalMinutes}m"
            else -> "< 1m"
        }
    }

    fun formatDateShort(context: Context, epochMs: Long): String {
        if (epochMs <= 0L) return ""
        val now = System.currentTimeMillis()
        // Feeds do publish episodes stamped in the future (a wrong clock or time zone). The
        // difference is then negative, which read as "Just now" for days on end.
        if (epochMs > now) {
            return DateUtils.formatDateTime(
                context,
                epochMs,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
            )
        }
        val diffHours = TimeUnit.MILLISECONDS.toHours(now - epochMs)
        return when {
            diffHours < 1 -> "Just now"
            diffHours < 24 -> "${diffHours}h ago"
            diffHours < 48 -> "Yesterday"
            else -> DateUtils.formatDateTime(
                context,
                epochMs,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
            )
        }
    }

    fun formatTimestamp(context: Context, epochMs: Long): String {
        if (epochMs <= 0L) return "Never"
        return DateUtils.formatDateTime(
            context,
            epochMs,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME
        )
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }

    /** `1×`, `1.25×`, `1.5×` … */
    fun formatSpeed(speed: Float): String {
        val text = String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')
        return "$text×"
    }
}
