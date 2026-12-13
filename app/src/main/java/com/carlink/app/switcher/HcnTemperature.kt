package com.carlink.app.switcher

private val outsideReading = Regex("""([+-]?[0-9]{1,3}(?:[.,][0-9])?) *° *([CF])""")

/** Show only a bounded, explicitly labelled temperature supplied by HCN CarInfo. */
internal fun hcnTemperature(raw: String?): String? {
    if (raw == null || raw.length > 16) return null
    val text = raw.trim().replace("℃", "°C").replace("℉", "°F").replace('−', '-')
    val (number, unit) = outsideReading.matchEntire(text)?.destructured ?: return null
    val value = number.replace(',', '.').toDoubleOrNull() ?: return null
    val celsius = if (unit == "C") value else (value - 32) / 1.8
    if (celsius !in -90.0..70.0) return null
    return "$number °$unit"
}
