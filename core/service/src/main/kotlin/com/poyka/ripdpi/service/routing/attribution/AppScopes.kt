package com.poyka.ripdpi.service.routing.attribution

import android.content.pm.PackageManager
import android.os.Build
import java.util.UUID

private const val AppTagLength = 18

object AppScopes {
    private val salt = UUID.randomUUID().toString()

    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    fun tag(packageName: String): String {
        val digest = UUID.nameUUIDFromBytes("$salt:$packageName".toByteArray()).toString()
        return digest.replaceRange(VersionIndex, VersionIndex + 1, "4").take(AppTagLength)
    }

    internal fun PackageManager.ruleTag(packageName: String): String {
        val uid = runCatching { getPackageUid(packageName, 0) }.getOrNull()
        return tag(if (uid == null) packageName else ownerName(uid))
    }

    internal fun PackageManager.ownerName(uid: Int): String = getPackagesForUid(uid)?.singleOrNull() ?: "uid:$uid"

    internal fun attributedScope(packageName: String): String =
        tag(packageName) + UUID.randomUUID().toString().drop(AppTagLength)

    internal fun unattributedScope(ownerName: String): String = tag(ownerName) + UnattributedSuffix

    private const val VersionIndex = 14
    private const val UnattributedSuffix = "-8000-000000000000"
}
