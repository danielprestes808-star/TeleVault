package com.drdisagree.teledrive.presentation.onboarding

enum class OnboardingStep {
    WELCOME,

    /**
     * Retired: the app ships its own API credentials, so this screen is never shown. The enum
     * keeps the slot only so old persisted step numbers stay meaningful.
     */
    API_CREDENTIALS,
    PHONE,
    EMAIL_ADDRESS,
    EMAIL_CODE,
    CODE,
    PASSWORD,
    PERMISSIONS,
    CHANNEL_SELECT,
    BACKUP_SETUP,
    DONE;

    fun displayNumber(counted: List<OnboardingStep>): Int =
        counted.indexOfLast { it.ordinal <= ordinal }.coerceAtLeast(0) + 1

    companion object {
        fun counted(
            includePermissions: Boolean,
            includeBackup: Boolean
        ): List<OnboardingStep> = buildList {
            add(WELCOME)
            add(PHONE)
            add(CODE)
            if (includePermissions) add(PERMISSIONS)
            add(CHANNEL_SELECT)
            if (includeBackup) add(BACKUP_SETUP)
        }
    }
}
