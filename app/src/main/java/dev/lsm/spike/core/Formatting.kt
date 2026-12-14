package dev.lsm.spike.core

fun time(ms: Long): String {
    val safeMs = ms.coerceAtLeast(0)
    return "%d:%02d".format(safeMs / 60_000, safeMs / 1_000 % 60)
}

fun friendly(error: Throwable): String = when (error) {
    is java.net.UnknownHostException, is java.net.ConnectException ->
        "Can't reach the server. Check your network and that the server is running."
    is java.net.SocketTimeoutException -> "The server took too long to answer."
    else -> error.message ?: "Something went wrong"
}