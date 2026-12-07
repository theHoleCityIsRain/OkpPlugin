package io.legado.app.exception

class NoStackTraceException(msg: String) : Exception(msg) {
    override fun fillInStackTrace(): Throwable = this
}
