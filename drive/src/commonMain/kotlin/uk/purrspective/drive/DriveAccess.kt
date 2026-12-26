package uk.purrspective.drive

/** What came back when the app asked Google for Drive access. */
sealed interface DriveAuth {
    data class Token(val token: String) : DriveAuth
    /** Google needs to show its permission screen first. */
    data class NeedsYou(val ask: DriveConsent) : DriveAuth
    data class Failed(val message: String) : DriveAuth
}

/** What the app needs to open Google's permission screen. */
expect class DriveConsent

/** Getting and dropping the token Google gives this device for someone's Drive. */
interface DriveAccess {
    /**
     * Asks Google for a Drive token. Once the person has said yes, this comes back without showing anything. It asks
     * for the account they connected, so their data never goes to another account. [pick] lets them choose the account.
     */
    suspend fun authorize(pick: Boolean = false): DriveAuth

    /** Drops a token Google no longer accepts, so the next [authorize] gets a new one. */
    suspend fun forget(token: String)

    /** Lets go of what this device remembers of the account. */
    suspend fun disconnect()
}
