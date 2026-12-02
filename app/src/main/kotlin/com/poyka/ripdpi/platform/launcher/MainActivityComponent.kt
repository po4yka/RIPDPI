package com.poyka.ripdpi.platform.launcher

import android.content.Context
import android.content.Intent

internal const val MainActivityClassName = "com.poyka.ripdpi.activities.MainActivity"

internal fun mainActivityIntent(context: Context): Intent = Intent().setClassName(context, MainActivityClassName)
