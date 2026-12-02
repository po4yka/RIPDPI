package com.poyka.ripdpi.platform.locale

import android.content.Context
import androidx.annotation.XmlRes
import com.poyka.ripdpi.R
import org.xmlpull.v1.XmlPullParser

object LocalesConfig {
    fun parse(
        context: Context,
        @XmlRes resId: Int = R.xml.locales_config,
    ): List<String> {
        val parser = context.resources.getXml(resId)
        return buildList {
            try {
                while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                    parser.readLocaleTag()?.let(::add)
                    parser.next()
                }
            } finally {
                parser.close()
            }
        }
    }

    private fun XmlPullParser.readLocaleTag(): String? {
        if (eventType != XmlPullParser.START_TAG || name != "locale") {
            return null
        }
        return getAttributeValue(
            "http://schemas.android.com/apk/res/android",
            "name",
        )?.takeIf(String::isNotBlank)
    }
}
