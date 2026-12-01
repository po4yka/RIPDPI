package com.poyka.ripdpi.data.profile

/** A synchronous command guard acquired before a database transaction on an IO thread. */
interface ProfileTransactionGuard {
    fun runIfCurrent(action: () -> Unit): Boolean
}
