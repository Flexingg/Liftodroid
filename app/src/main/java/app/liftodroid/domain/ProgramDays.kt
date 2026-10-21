package app.liftodroid.domain

/** One day of a program, addressed the way the API wants it (week + dayInWeek). */
data class ProgramDay(val week: Int, val weekName: String?, val dayInWeek: Int, val day: Int, val name: String)

/**
 * The API has no "list days" endpoint; a program's structure lives only in its Liftoscript text as headings:
 * `# Week 1` starts a week and `## Day name` a day within it. A program with no week heading is one week.
 */
object ProgramDays {
    fun parse(text: String): List<ProgramDay> {
        val days = mutableListOf<ProgramDay>()
        var week = 0
        var weekName: String? = null
        var dayInWeek = 0
        for (raw in text.lines()) {
            val line = raw.trim()
            when {
                line.startsWith("## ") && !line.startsWith("### ") -> {
                    if (week == 0) week = 1
                    dayInWeek++
                    days += ProgramDay(week, weekName, dayInWeek, days.size + 1, line.removePrefix("## ").trim().ifEmpty { "Day $dayInWeek" })
                }
                line.startsWith("# ") -> {
                    week++
                    weekName = line.removePrefix("# ").trim().ifEmpty { null }
                    dayInWeek = 0
                }
            }
        }
        return days
    }
}
