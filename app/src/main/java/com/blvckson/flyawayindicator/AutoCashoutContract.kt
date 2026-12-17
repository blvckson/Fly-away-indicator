package com.blvckson.flyawayindicator

internal object AutoCashoutContract {
    const val ACTION_TRIGGER = "com.blvckson.flyawayindicator.AUTO_CASHOUT_TRIGGER"
    const val ACTION_STATUS = "com.blvckson.flyawayindicator.AUTO_CASHOUT_STATUS"
    const val EXTRA_ROUND_GENERATION = "round_generation"
    const val EXTRA_TRIGGER_ELAPSED_MS = "trigger_elapsed_ms"
    const val EXTRA_STATUS = "status"

    const val PREFS_NAME = "auto_cashout"
    const val PREF_ARMED = "armed"
}
