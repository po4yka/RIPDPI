package com.poyka.ripdpi.data.secret

import android.content.SharedPreferences

internal fun SharedPreferences.Editor.commitOrThrow() {
    check(commit()) { "Could not durably persist profile state" }
}
