package com.hozorban.app

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Shared Supabase access + persisted session (used by both the activity and the tracking service). */
object SupabaseApi {

    const val URL_BASE = "https://uvwymekwjcuvfdnestnp.supabase.co"
    // Public (publishable) key only. Never put a service_role key in the app.
    const val KEY = "sb_publishable_QT-QJeev0Y7uXCyrPY7Zbw_-CrRsgew"

    private const val PREFS = "hozorban_session"

    @Volatile private var cachedEmployeeId: Long? = null

    class ApiException(message: String, val code: Int) : Exception(message)

    // ---------- session storage (app-private, allowBackup=false) ----------

    fun saveSession(ctx: Context, json: JSONObject, username: String?) {
        val expiresIn = json.optLong("expires_in", 3600L)
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        e.putString("access_token", json.optString("access_token"))
        e.putString("refresh_token", json.optString("refresh_token"))
        e.putLong("expires_at", System.currentTimeMillis() + expiresIn * 1000L)
        if (username != null) e.putString("username", username)
        e.apply()
    }

    fun clearSession(ctx: Context) {
        cachedEmployeeId = null
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun savedUsername(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("username", null)

    fun hasSession(ctx: Context): Boolean =
        !ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("refresh_token", null).isNullOrEmpty()

    /**
     * Returns a valid access token. Refreshes it (and stores the new pair) when it is about to expire.
     * Must be called off the main thread. Returns null when there is no session or it was rejected.
     */
    @Synchronized
    fun validToken(ctx: Context): String? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val token = p.getString("access_token", null)
        val refresh = p.getString("refresh_token", null)
        val expiresAt = p.getLong("expires_at", 0L)

        if (!token.isNullOrEmpty() && System.currentTimeMillis() < expiresAt - 60_000L) return token
        if (refresh.isNullOrEmpty()) return null

        return try {
            val body = JSONObject().put("refresh_token", refresh)
            val res = request("/auth/v1/token?grant_type=refresh_token", body.toString(), null)
            val json = JSONObject(res)
            if (json.optString("access_token").isEmpty()) return null
            saveSession(ctx, json, null)
            json.getString("access_token")
        } catch (e: ApiException) {
            // 400/401/403 = refresh token revoked or account banned: the session is dead.
            if (e.code in 400..403) clearSession(ctx)
            null
        } catch (e: Exception) {
            // network problem: keep the session and try again later
            null
        }
    }

    // ---------- HTTP ----------

    fun request(
        path: String,
        body: String?,
        token: String?,
        method: String = "POST",
        extraHeaders: Map<String, String> = emptyMap()
    ): String {
        val c = URL(URL_BASE + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 15000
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
