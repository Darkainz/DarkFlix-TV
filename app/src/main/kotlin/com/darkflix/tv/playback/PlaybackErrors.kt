package com.darkflix.tv.playback

/**
 * French messages for Media3 playback errors, keyed by `PlaybackException.errorCode`.
 *
 * Media3 groups its codes by thousands (1xxx misc, 2xxx input/output, 3xxx parsing, 4xxx decoding,
 * 5xxx audio track, 6xxx DRM); the ranges are used here so this stays a pure, testable function.
 * Messages never contain the stream URL.
 */
object PlaybackErrors {
    const val ERROR_CODE_BEHIND_LIVE_WINDOW = 1002
    const val ERROR_CODE_IO_NETWORK_CONNECTION_FAILED = 2001
    const val ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT = 2002
    const val ERROR_CODE_IO_BAD_HTTP_STATUS = 2004
    const val ERROR_CODE_IO_FILE_NOT_FOUND = 2005
    const val ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED = 2007
    const val ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED = 3003

    fun messageFor(errorCode: Int): String = when {
        errorCode == ERROR_CODE_BEHIND_LIVE_WINDOW -> "Le direct a pris trop d’avance. Réessayez."
        errorCode == ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "Connexion au flux impossible. Vérifiez le réseau."
        errorCode == ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Le serveur du flux ne répond pas."
        errorCode == ERROR_CODE_IO_BAD_HTTP_STATUS -> "Le serveur a refusé la lecture (lien expiré ou accès refusé)."
        errorCode == ERROR_CODE_IO_FILE_NOT_FOUND -> "La vidéo est introuvable sur le serveur."
        errorCode == ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> "Ce flux non sécurisé (http) n’est pas autorisé."
        errorCode in 2000..2999 -> "Erreur réseau pendant la lecture."
        errorCode in 3000..3999 -> "Le flux vidéo est illisible."
        errorCode in 4000..4999 -> "Ce format vidéo n’est pas pris en charge par cet appareil."
        errorCode in 5000..5999 -> "La piste audio ne peut pas être lue sur cet appareil."
        errorCode in 6000..6999 -> "Ce contenu est protégé et ne peut pas être lu ici."
        else -> "Impossible de lire ce flux vidéo."
    }

    /** Whether trying the same source again may help (transient network problems). */
    fun isRetryable(errorCode: Int): Boolean = errorCode == ERROR_CODE_BEHIND_LIVE_WINDOW || errorCode in 2000..2999

    /** A refused, missing or unreadable stream should try another route rather than stop at an error. */
    fun shouldAutoTryNext(errorCode: Int): Boolean =
        errorCode == ERROR_CODE_IO_BAD_HTTP_STATUS ||
            errorCode == ERROR_CODE_IO_FILE_NOT_FOUND ||
            errorCode in 3000..3999
}
