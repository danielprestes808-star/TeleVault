package com.drdisagree.teledrive.core.update

/**
 * One place for the project's public links. The in-app update check reads [LATEST_RELEASE_API], so
 * pointing the app at another fork is a two-line change here.
 */
object AppLinks {

    const val OWNER = "danielprestes808-star"

    const val REPO = "TeleVault"

    const val REPOSITORY = "https://github.com/$OWNER/$REPO"

    const val RELEASES = "$REPOSITORY/releases"

    const val ISSUES = "$REPOSITORY/issues"

    /** GitHub's public "latest release" endpoint, which needs no token. */
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"

    const val TELEGRAM = "https://t.me/DrDsProjects"

    const val DONATE = "https://www.buymeacoffee.com/DrDisagree"
}
