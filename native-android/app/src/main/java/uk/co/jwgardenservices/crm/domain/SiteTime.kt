package uk.co.jwgardenservices.crm.domain

/** Time on site, from the phone noticing arrival and departure, as hours to log. */
object SiteTime {
    /** Under this long is driving past, not a visit. */
    private const val MIN_MINUTES = 10L

    /**
     * Hours between arriving and leaving, to the nearest quarter hour, or null
     * when either is missing or it was too short to be a visit.
     */
    fun hours(arrivedAt: Long?, leftAt: Long?): Double? {
        if (arrivedAt == null || leftAt == null || leftAt <= arrivedAt) return null
        val minutes = (leftAt - arrivedAt) / 60_000
        if (minutes < MIN_MINUTES) return null
        val quarters = Math.round(minutes / 15.0).coerceAtLeast(1)
        return quarters / 4.0
    }

    /** "1h 50m", "45m". */
    fun label(arrivedAt: Long, leftAt: Long): String {
        val minutes = ((leftAt - arrivedAt) / 60_000).coerceAtLeast(0)
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0L -> "${m}m"
            m == 0L -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }
}
