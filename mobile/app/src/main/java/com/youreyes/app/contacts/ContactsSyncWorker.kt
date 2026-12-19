package com.youreyes.app.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.youreyes.app.actions.ContactLookup
import com.youreyes.app.actions.EmergencyCall
import com.youreyes.app.actions.emergencyRecipient
import com.youreyes.app.core.AppConfig
import com.youreyes.app.network.DeviceApiClient
import com.youreyes.app.network.HttpStatusException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ContactsSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        if (!ContactsSync.allowed(context)) return@withContext Result.success()
        val credentials = AppConfig.deviceCredentials(context) ?: return@withContext Result.success()
        val prefs = AppConfig.prefs(context)
        val user = prefs.getString(AppConfig.KEY_USER_ID, null) ?: return@withContext Result.success()
        val device = prefs.getString(AppConfig.KEY_DEVICE_ID, null) ?: return@withContext Result.success()
        val hashKey = "contacts_hash:${credentials.baseUrl}:$user:$device"
        val book = try {
            readBook(context) ?: return@withContext Result.retry()
        } catch (_: SecurityException) {
            return@withContext Result.success() // Permission was revoked during the query.
        }
        val known = inputData.getString(ContactsSync.KNOWN_HASH)
        if (!book.needsUpload(prefs.getString(hashKey, null), known)) {
            return@withContext Result.success()
        }
        if (!ContactsSync.allowed(context) || AppConfig.deviceCredentials(context) != credentials ||
            prefs.getString(AppConfig.KEY_USER_ID, null) != user ||
            prefs.getString(AppConfig.KEY_DEVICE_ID, null) != device
        ) return@withContext Result.success()
        DeviceApiClient().syncContacts(credentials.baseUrl, credentials.bearerToken, user, device, book)
            .fold(
                onSuccess = {
                    if (prefs.edit().putString(hashKey, book.hash).commit()) Result.success()
                    else Result.retry()
                },
                onFailure = {
                    if (it is HttpStatusException && it.status in 400..499 && it.status != 429) {
                        Result.failure()
                    } else Result.retry()
                },
            )
    }

    private fun readBook(context: Context): ContactSnapshot? =
        context.contentResolver.query(
            Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, null,
        )?.use { cursor ->
            val rows = mutableListOf<Pair<String, String>>()
            while (cursor.moveToNext()) {
                val name = cursor.getString(0) ?: continue
                val number = cursor.getString(1) ?: continue
                rows += name to number
            }
            // The same resolution as the emergency call itself, so the spoken name is who gets dialled.
            val emergency = emergencyRecipient(EmergencyCall.savedNumber(context)) {
                ContactLookup.findByName(context, it)
            }
            ContactSnapshot.from(rows, emergency.orEmpty())
        }
}

internal object ContactsSync {
    const val KNOWN_HASH = "known_hash"
    private const val WORK_NAME = "contacts-sync"
    private const val DEBOUNCE_MS = 3_000L
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var observed = false

    fun allowed(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    /** Register once per process, keeping the observer active while the app runs in background. */
    fun observe(context: Context) {
        if (observed || !allowed(context)) return
        val app = context.applicationContext
        val sync = Runnable { enqueue(app) }
        val observer = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                main.removeCallbacks(sync)
                main.postDelayed(sync, DEBOUNCE_MS)
            }
        }
        try {
            app.contentResolver.registerContentObserver(ContactsContract.AUTHORITY_URI, true, observer)
            observed = true
        } catch (_: SecurityException) {
            // The next permission grant or resume can register the observer again.
        }
    }

    fun enqueue(context: Context, serverHash: String? = null) {
        if (!allowed(context)) return
        val request = OneTimeWorkRequestBuilder<ContactsSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(KNOWN_HASH to serverHash))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request,
        )
    }
}
