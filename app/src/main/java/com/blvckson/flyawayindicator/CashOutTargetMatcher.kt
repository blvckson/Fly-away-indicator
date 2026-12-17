package com.blvckson.flyawayindicator

/** Strict matcher: generic words such as "collect", "cash" or "bet" are never targets. */
internal object CashOutTargetMatcher {
    private val targetPattern = Regex(
        """^cash[\s-]*out(?:\s+(?:[$€£₹]\s*)?[0-9]+(?:[.,][0-9]+)?\s*(?:[x×]|INR|UGX|USD|EUR|KES|GHS|TZS)?)?$""",
        RegexOption.IGNORE_CASE
    )

    fun matches(label: String?): Boolean {
        if (label.isNullOrBlank()) return false
        return targetPattern.matches(label.trim())
    }
}
