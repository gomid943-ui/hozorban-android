package com.hozorban.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Shared Supabase access + persisted session (used by both the activity and the tracking service). */
object SupabaseApi {

    const val URL_BASE = "https://uvwymekwjcuvfdnestnp.supabase.co"
    // Public (publishable) key only. Never put a service_role key in the app.
    const val KEY = "sb_publishable_QT-QJeev0Y7uXCyrPY7Zbw_-CrRsgew"

    private const val PREFS = "hozorban_session"
    private const val SESSION_BLOB = "session_blob"
    private const val SESSION_KEY_ALIAS = "hozorban_employee_session_v1"

    @Volatile private var cachedEmployeeId: Long? = null

    class ApiException(message: String, val code: Int) : Exception(message)


    // ---------- encrypted session storage (Android Keystore; allowBackup=false) ----------

    private fun sessionKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(SESSION_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                SESSION_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encryptSession(plainText: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, sessionKey())
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decryptSession(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        require(combined.size > 12) { "Invalid encrypted session" }
        val iv = combined.copyOfRange(0, 12)
        val encrypted = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, sessionKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    /** Read encrypted data; migrate legacy plaintext preferences exactly once. */
    @Synchronized
    private fun readSession(ctx: Context): JSONObject? {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = prefs.getString(SESSION_BLOB, null)
        if (!encrypted.isNullOrEmpty()) {
            return try {
                val session = JSONObject(decryptSession(encrypted))
                // Sessions created before the first-login OTP requirement must be re-verified once.
                if (!session.optBoolean("otp_verified", false)) {
                    prefs.edit().clear().commit()
                    try {
                        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(SESSION_KEY_ALIAS)
                    } catch (_: Exception) {}
                    cachedEmployeeId = null
                    null
                } else session
            } catch (e: Exception) {
                prefs.edit().clear().commit()
                try {
                    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(SESSION_KEY_ALIAS)
                } catch (_: Exception) {}
                cachedEmployeeId = null
                null
            }
        }

        // Legacy plaintext sessions predate OTP verification and must not bypass the new first-login check.
        val legacyRefresh = prefs.getString("refresh_token", null)
        if (!legacyRefresh.isNullOrEmpty()) {
            prefs.edit().clear().commit()
            cachedEmployeeId = null
            return null
        }
        return null
    }

    @Synchronized
    private fun writeSession(ctx: Context, session: JSONObject) {
        val blob = encryptSession(session.toString())
        val saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().clear().putString(SESSION_BLOB, blob).commit()
        check(saved) { "ذخیره امن نشست انجام نشد." }
    }

    fun saveSession(ctx: Context, json: JSONObject, username: String?) {
        val previousUsername = if (username == null) savedUsername(ctx) else username
        val session = JSONObject()
            .put("access_token", json.optString("access_token"))
            .put("refresh_token", json.optString("refresh_token"))
            .put("expires_at", System.currentTimeMillis() + json.optLong("expires_in", 3600L) * 1000L)
            .put("username", previousUsername ?: "")
            .put("otp_verified", true)
        writeSession(ctx, session)
    }

    fun clearSession(ctx: Context) {
        cachedEmployeeId = null
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        try {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(SESSION_KEY_ALIAS)
        } catch (_: Exception) {}
    }

    fun savedUsername(ctx: Context): String? =
        readSession(ctx)?.optString("username")?.ifEmpty { null }

    fun hasSession(ctx: Context): Boolean {
        val session = readSession(ctx) ?: return false
        return session.optBoolean("otp_verified", false) &&
            !session.optString("refresh_token").isNullOrEmpty()
    }

    /**
     * Returns a valid access token. Refreshes it (and stores the new pair) when it is about to expire.
     * Must be called off the main thread. Returns null when there is no session or it was rejected.
     */
    @Synchronized
    fun validToken(ctx: Context): String? {
        val session = readSession(ctx) ?: return null
        val token = session.optString("access_token")
        val refresh = session.optString("refresh_token")
        val expiresAt = session.optLong("expires_at", 0L)

        if (token.isNotEmpty() && System.currentTimeMillis() < expiresAt - 60_000L) return token
        if (refresh.isEmpty()) return null

        return try {
            val body = JSONObject().put("refresh_token", refresh)
            val res = request("/auth/v1/token?grant_type=refresh_token", body.toString(), null)
            val json = JSONObject(res)
            if (json.optString("access_token").isEmpty()) return null
            saveSession(ctx, json, null)
            json.getString("access_token")
        } catch (e: ApiException) {
            if (e.code in 400..403) clearSession(ctx)
            null
        } catch (e: Exception) {
            null
        }
    }

    // ---------- HTTP ----------

    fun request(
        path: String,
        body: String?,
        token: String?,
        method: String = "POST",
        extraHeaders: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = 15000
    ): String {
        val c = URL(URL_BASE + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = readTimeoutMs
            c.setRequestProperty("apikey", KEY)
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Authorization", "Bearer ${token ?: KEY}")
            for ((k, v) in extraHeaders) c.setRequestProperty(k, v)
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }

            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw ApiException(friendlyError(text, code), code)
            return text
        } finally {
            c.disconnect()
        }
    }


    // ---------- employee id, storage ----------

    /** The employee row id of the signed-in user (needed for inserts). Call off the main thread. */
    fun employeeId(token: String): Long {
        cachedEmployeeId?.let { return it }
        val uid = userId(token) ?: throw Exception("نشست شما معتبر نیست؛ دوباره وارد شوید.")
        val arr = org.json.JSONArray(request("/rest/v1/employees?select=id,is_active&user_id=eq.$uid", null, token, "GET"))
        if (arr.length() == 0) throw Exception("برای این حساب، پرونده کارمندی پیدا نشد.")
        val row = arr.getJSONObject(0)
        if (!row.isNull("is_active") && !row.optBoolean("is_active", true)) {
            throw Exception("حساب شما غیرفعال شده است؛ با مدیر مجموعه تماس بگیرید.")
        }
        val id = row.getLong("id")
        cachedEmployeeId = id
        return id
    }

    /** Uploads a file to a private storage bucket. */
    fun uploadObject(bucket: String, path: String, bytes: ByteArray, contentType: String, token: String) {
        val c = URL("$URL_BASE/storage/v1/object/$bucket/$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.setRequestProperty("apikey", KEY)
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", contentType)
            c.setFixedLengthStreamingMode(bytes.size)
            c.doOutput = true
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            if (code !in 200..299) {
                val text = c.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                throw ApiException(friendlyError(text, code), code)
            }
        } finally {
            c.disconnect()
        }
    }

    fun deleteObject(bucket: String, path: String, token: String) {
        try { request("/storage/v1/object/$bucket/$path", null, token, "DELETE") } catch (e: Exception) {}
    }

    /** A temporary (1 hour) download address of a private file. */
    fun signedUrl(bucket: String, path: String, token: String): String {
        val res = request("/storage/v1/object/sign/$bucket/$path", JSONObject().put("expiresIn", 3600).toString(), token)
        val signed = JSONObject(res).getString("signedURL")
        return URL_BASE + "/storage/v1" + signed
    }

    /** User id (the "sub" claim) read from the access token. */
    fun userId(token: String): String? = try {
        val payload = token.split(".")[1]
        val bytes = android.util.Base64.decode(payload, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
        JSONObject(String(bytes, Charsets.UTF_8)).optString("sub").ifEmpty { null }
    } catch (e: Exception) {
        null
    }

    /** Turns Supabase / PostgREST JSON errors into a short Persian message. */
    fun friendlyError(raw: String, code: Int): String {
        val msg = try {
            val j = JSONObject(raw)
            j.optString("msg").ifEmpty {
                j.optString("message").ifEmpty {
                    j.optString("error_description").ifEmpty { j.optString("error") }
                }
            }
        } catch (e: Exception) {
            raw
        }
        val m = msg.lowercase()
        return when {
            m.contains("invalid login credentials") -> "نام کاربری یا رمز عبور اشتباه است."
            m.contains("banned") -> "حساب شما غیرفعال شده است؛ با مدیر مجموعه تماس بگیرید."
            m.contains("jwt expired") || m.contains("invalid jwt") -> "نشست شما منقضی شده است؛ دوباره وارد شوید."
            m.contains("too many requests") || m.contains("rate limit") -> "تعداد تلاش‌ها زیاد است؛ چند دقیقه بعد دوباره امتحان کنید."
            msg.isNotBlank() -> msg
            else -> "خطای سرور ($code)"
        }
    }
}
