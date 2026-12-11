package com.westly.neribogroup.link

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder

/**
 * The private door between Solar Room and Storage Room on the same phone. Both sides only talk to an app that is
 * signed with the same key: Android enforces the "signature" permission, and each side also checks the signature
 * itself. Only short facts pass (power on or off, equipment names and numbers). No PIN, money or company records.
 */
object PowerLink {
    const val SOLAR_PACKAGE = "com.westly.neribogroup.solar"
    const val ROOM_PACKAGE = "com.westly.neribogroup.room"

    /** Answered by Solar Room: is there power, and when was there none. */
    val POWER_URI: Uri = Uri.parse("content://com.westly.neribogroup.solar.power/state")

    /** Answered by Storage Room: the solar equipment from the company list. */
    val EQUIPMENT_URI: Uri = Uri.parse("content://com.westly.neribogroup.room.equipment/list")

    /** True when the app that owns this address is installed and signed with our key. */
    fun trusted(context: Context, uri: Uri): Boolean {
        val owner = context.packageManager.resolveContentProvider(uri.authority ?: return false, 0) ?: return false
        return context.packageManager.checkSignatures(context.packageName, owner.packageName) ==
            PackageManager.SIGNATURE_MATCH
    }

    /** Inside a provider: true when the app asking is signed with our key. */
    fun callerTrusted(context: Context): Boolean =
        context.packageManager.checkSignatures(android.os.Process.myUid(), Binder.getCallingUid()) ==
            PackageManager.SIGNATURE_MATCH

    /** The one text value a provider answers with, or null when it cannot be had. */
    fun ask(context: Context, uri: Uri): String? = try {
        if (!trusted(context, uri)) {
            null
        } else {
            context.contentResolver.query(uri, null, null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }
    } catch (e: Exception) {
        null
    }
}
