package cafe.kankipro.vpn

/**
 * What an exception may say in the system log. Its message can hold a file, an address or a part of a config, and in a
 * release the log is read by whoever has the phone on a cable: only its kind goes there. A debug build says all of it.
 */
internal fun Throwable.forLog(debug: Boolean = BuildConfig.DEBUG): String =
    if (debug) "${javaClass.simpleName}: $message" else javaClass.simpleName
