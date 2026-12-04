package com.jois.call_log_fetcher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.Build
import android.provider.CallLog
import android.telephony.SubscriptionManager
import android.util.Log
import androidx.core.content.ContextCompat
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

class CallLogFetcherPlugin : FlutterPlugin, MethodChannel.MethodCallHandler {

    private lateinit var channel: MethodChannel
    private var context: Context? = null

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        context = binding.applicationContext

        // Keep this channel name identical to the Dart MethodChannel name.
        channel = MethodChannel(
            binding.binaryMessenger,
            "com.jois.app/platfroms"
        )
        channel.setMethodCallHandler(this)
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        context = null
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "getCallLogs" -> {
                val fromTimestamp =
                    call.argument<Number>("from")?.toLong() ?: 0L

                val toTimestamp =
                    call.argument<Number>("to")?.toLong()
                        ?: System.currentTimeMillis()

                val ctx = context

                if (ctx == null) {
                    result.error(
                        "CONTEXT_UNAVAILABLE",
                        "Plugin context is unavailable",
                        null
                    )
                    return
                }

                val hasPermission = ContextCompat.checkSelfPermission(
                    ctx,
                    Manifest.permission.READ_CALL_LOG
                ) == PackageManager.PERMISSION_GRANTED

                if (!hasPermission) {
                    result.error(
                        "PERMISSION_DENIED",
                        "Call log permission not granted",
                        null
                    )
                    return
                }

                try {
                    result.success(
                        getCallLogsFormatted(ctx, fromTimestamp, toTimestamp)
                    )
                } catch (e: Exception) {
                    result.error(
                        "CALL_LOG_ERROR",
                        e.message ?: "Unable to fetch call logs",
                        null
                    )
                }
            }

            else -> result.notImplemented()
        }
    }

    /**
     * Builds a SIM lookup using subscription ID and ICCID.
     *
     * This is optional enrichment. If permission is missing or the device
     * does not expose subscription information, an empty map is returned.
     */
    private fun getSimMap(ctx: Context): Map<String, Map<String, Any?>> {
        val simMap = mutableMapOf<String, Map<String, Any?>>()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) {
            return simMap
        }

        val hasPhoneStatePermission = ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPhoneStatePermission) {
            return simMap
        }

        try {
            val subscriptionManager =
                ctx.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE)
                    as? SubscriptionManager ?: return simMap

            @Suppress("MissingPermission")
            val subscriptions =
                subscriptionManager.activeSubscriptionInfoList ?: return simMap

            for (subscription in subscriptions) {
                val slotIndex = subscription.simSlotIndex

                val simInfo = mapOf<String, Any?>(
                    // SubscriptionInfo uses zero-based slot indexes.
                    // Expose a one-based slot number when available.
                    "simSlot" to if (slotIndex >= 0) slotIndex + 1 else null,
                    "simSubscriptionId" to subscription.subscriptionId,
                    "simDisplayName" to subscription.displayName?.toString(),
                    "simCarrierName" to subscription.carrierName?.toString()
                )

                simMap[subscription.subscriptionId.toString()] = simInfo

                val iccId = subscription.iccId
                if (!iccId.isNullOrBlank()) {
                    simMap[iccId] = simInfo
                }
            }
        } catch (e: SecurityException) {
            Log.w("CallLogFetcher", "SIM information permission unavailable", e)
        } catch (e: Exception) {
            // SIM lookup must not prevent call-log retrieval.
            Log.w("CallLogFetcher", "Unable to retrieve SIM information", e)
        }

        return simMap
    }

    private fun getCallLogsFormatted(
        ctx: Context,
        from: Long,
        to: Long
    ): List<Map<String, Any?>> {

        val callLogs = mutableListOf<Map<String, Any?>>()
        val simMap = getSimMap(ctx)

        ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            null,
            "${CallLog.Calls.DATE} BETWEEN ? AND ?",
            arrayOf(from.toString(), to.toString()),
            "${CallLog.Calls.DATE} DESC"
        )?.use { cursor ->

            val columnNames = cursor.columnNames

            val numberIndex = cursor.getColumnIndex(CallLog.Calls.NUMBER)
            val typeIndex = cursor.getColumnIndex(CallLog.Calls.TYPE)
            val dateIndex = cursor.getColumnIndex(CallLog.Calls.DATE)
            val durationIndex = cursor.getColumnIndex(CallLog.Calls.DURATION)

            val phoneAccountIdIndex =
                cursor.getColumnIndex(CallLog.Calls.PHONE_ACCOUNT_ID)

            val simSlotIndex = cursor.getColumnIndex("sim_slot")
            val simDisplayNameIndex =
                cursor.getColumnIndex("sim_display_name")
            val simCarrierNameIndex =
                cursor.getColumnIndex("sim_carrier_name")
            val subscriptionIdIndex =
                cursor.getColumnIndex("subscription_id")

            while (cursor.moveToNext()) {

                val callLog = mutableMapOf<String, Any?>()

                for (i in columnNames.indices) {
                    callLog[columnNames[i]] = readCursorValue(cursor, i)
                }

                // Normalize the core fields for a stable Dart API.
                val number = getStringOrNull(cursor, numberIndex) ?: ""
                val callType = getLongOrNull(cursor, typeIndex)
                val date = getLongOrNull(cursor, dateIndex) ?: 0L
                val duration = getLongOrNull(cursor, durationIndex) ?: 0L

                // First use SIM information already supplied by the call-log
                // provider. Only fall back to SubscriptionManager if missing.
                val phoneAccountId =
                    getStringOrNull(cursor, phoneAccountIdIndex)

                val subscriptionId =
                    getStringOrNull(cursor, subscriptionIdIndex)

                val sim = phoneAccountId?.let { simMap[it] }
                    ?: subscriptionId?.let { simMap[it] }

                val simSlot =
                    getLongOrNull(cursor, simSlotIndex)?.toInt()
                        ?: sim?.get("simSlot") as? Int

                val simDisplayName =
                    getStringOrNull(cursor, simDisplayNameIndex)
                        ?: sim?.get("simDisplayName") as? String

                val simCarrierName =
                    getStringOrNull(cursor, simCarrierNameIndex)
                        ?: sim?.get("simCarrierName") as? String

                // Stable, normalized fields consumed by Dart.
                callLog["number"] = number
                callLog["callType"] = callType
                callLog["date"] = date
                callLog["duration"] = duration
                callLog["simSlot"] = simSlot
                callLog["simDisplayName"] = simDisplayName
                callLog["simCarrierName"] = simCarrierName

                callLogs.add(callLog)
            }
        }

        return callLogs
    }

    private fun readCursorValue(cursor: Cursor, index: Int): Any? {
        return when (cursor.getType(index)) {
            Cursor.FIELD_TYPE_NULL -> null
            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
            Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
            Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
            Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(index)
            else -> null
        }
    }

    private fun getStringOrNull(cursor: Cursor, index: Int): String? {
        return if (index >= 0 && !cursor.isNull(index)) {
            cursor.getString(index)
        } else {
            null
        }
    }

    private fun getLongOrNull(cursor: Cursor, index: Int): Long? {
        return if (index >= 0 && !cursor.isNull(index)) {
            cursor.getLong(index)
        } else {
            null
        }
    }
}