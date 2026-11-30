package com.sajidalam.familygps

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        const val MODE_OFFICE = "Office"
        const val MODE_HOME = "Home"
        private const val PREFS_NAME = "srk_gps_offline_prefs"
        private const val KEY_OFFLINE_QUEUE = "offline_queue_json"
        private const val KEY_TELEMETRY_TOKEN = "telemetry_token"

        // Local updated IP: 192.168.1.2:8085 (update to AWS public URL/IP when deploying to cloud)
        private const val DESKTOP_BASE_URL = "http://192.168.1.2:8085"
        private const val DESKTOP_SYNC_URL = "$DESKTOP_BASE_URL/api/sync"
        private const val DESKTOP_BOOKER_RETURN_URL = "$DESKTOP_BASE_URL/api/booker_return"
        private const val DESKTOP_STATUS_URL = "$DESKTOP_BASE_URL/api/status"
        private const val SYNC_BATCH_SIZE = 25
    }

    private object DesktopSyncClient {
        fun isServerReachable(timeoutMs: Int = 2500): Boolean {
            var conn: HttpURLConnection? = null
            return try {
                val url = URL(DESKTOP_STATUS_URL)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                }
                val code = conn.responseCode
                code in 200..299
            } catch (_: Exception) {
                try {
                    val baseUrl = URL(DESKTOP_BASE_URL)
                    val baseConn = (baseUrl.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = timeoutMs
                        readTimeout = timeoutMs
                    }
                    val ok = baseConn.responseCode in 200..299
                    baseConn.disconnect()
                    ok
                } catch (_: Exception) {
                    false
                }
            } finally {
                conn?.disconnect()
            }
        }

        fun postBatch(records: JSONArray, telemetryToken: String = "", timeoutMs: Int = 8000): Boolean {
            if (records.length() == 0) return true
            var conn: HttpURLConnection? = null
            return try {
                val url = URL(DESKTOP_SYNC_URL)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Connection", "close")
                    if (telemetryToken.isNotBlank()) {
                        setRequestProperty("X-Telemetry-Token", telemetryToken)
                    }
                }

                val payloadObj = JSONObject().apply {
                    put("logs", records)
                    if (telemetryToken.isNotBlank()) {
                        put("telemetry_token", telemetryToken)
                    }
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payloadObj.toString())
                    writer.flush()
                }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.let { input ->
                    BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
                }.orEmpty()

                if (code in 200..299) {
                    if (body.isBlank()) true
                    else {
                        val json = JSONObject(body)
                        val st = json.optString("status")
                        st == "synced" || st == "ok" || json.optBoolean("ok", true)
                    }
                } else {
                    false
                }
            } catch (_: Exception) {
                false
            } finally {
                conn?.disconnect()
            }
        }

        fun postBookerReturn(returnPayload: JSONObject, telemetryToken: String = "", timeoutMs: Int = 6000): Boolean {
            var conn: HttpURLConnection? = null
            return try {
                if (telemetryToken.isNotBlank() && !returnPayload.has("telemetry_token")) {
                    returnPayload.put("telemetry_token", telemetryToken)
                }
                val url = URL(DESKTOP_BOOKER_RETURN_URL)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Connection", "close")
                    if (telemetryToken.isNotBlank()) {
                        setRequestProperty("X-Telemetry-Token", telemetryToken)
                    }
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(returnPayload.toString())
                    writer.flush()
                }

                val code = conn.responseCode
                code in 200..299
            } catch (_: Exception) {
                false
            } finally {
                conn?.disconnect()
            }
        }
    }

    private var selectedMode: String = MODE_OFFICE
    private var activeSessionMode: String? = null
    private var activeSessionId: String? = null
    private var isSessionActive: Boolean = false

    private var isTokenActivated: Boolean = false
    private var activeToken: String? = null
    private var generatedToken: String = ""
    private val usedTokens = mutableSetOf<String>()

    private var isServerConnected: Boolean = false
    private var isConnectingState: Boolean = false

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private var locationManager: LocationManager? = null
    private var locationListener: LocationListener? = null
    private var lastKnownLocation: Location? = null
    private var sessionStartMillis: Long = 0L
    private var stationarySinceMillis: Long = 0L
    private var stopsCount: Int = 0

    private var spin3DAnimator: ObjectAnimator? = null
    private var radarPulseAnimator: AnimatorSet? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    private var ivArrowIcon: ImageView? = null
    private var ivRadarSignal: View? = null
    private var statusBanner: LinearLayout? = null
    private var tvGpsStatus: TextView? = null
    private var tvStatusDetail: TextView? = null
    private var tvSelectedMode: TextView? = null
    private var tvTokenLogInfo: TextView? = null
    private var tvLastSync: TextView? = null
    private var tvBatteryInfo: TextView? = null
    private var tvStayAndDirection: TextView? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineOk = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseOk = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (!fineOk && !coarseOk) {
            tvTokenLogInfo?.text = "Permission Note: Location permission needed for GPS tracking"
        } else {
            tvTokenLogInfo?.text = "Permission Ready: Location access granted"
            if (isSessionActive) {
                startGpsUpdates()
            }
        }
    }

    private val syncTicker = object : Runnable {
        override fun run() {
            if (!isSessionActive) return
            captureAndProcessTelemetry()
            uiHandler.postDelayed(this, 5000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val systemName = getString(R.string.app_name)

        statusBanner = findViewById(R.id.statusBanner)
        tvGpsStatus = findViewById(R.id.tvGpsStatus)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)

        ivArrowIcon = findViewById(R.id.ivArrowIcon)
        ivRadarSignal = findViewById(R.id.ivRadarSignal)
        ivRadarSignal?.visibility = View.INVISIBLE

        val density = resources.displayMetrics.density
        ivArrowIcon?.cameraDistance = 8000f * density

        val btnModeOffice = findViewById<Button?>(R.id.btnModeOffice)
        val btnModeFamily = findViewById<Button?>(R.id.btnModeFamily)
        tvSelectedMode = findViewById(R.id.tvSelectedMode)

        btnModeOffice?.visibility = View.VISIBLE
        btnModeFamily?.visibility = View.VISIBLE
        btnModeFamily?.text = MODE_HOME

        val etDeviceId = findViewById<EditText>(R.id.etDeviceId)
        val tvReceivedToken = findViewById<TextView>(R.id.tvReceivedToken)
        val btnPasteToken = findViewById<Button>(R.id.btnPasteToken)
        val etToken = findViewById<EditText>(R.id.etToken)
        val btnVerifyToken = findViewById<Button>(R.id.btnVerifyToken)
        val tokenLogView = findViewById<TextView>(R.id.tvTokenLogInfo)
        this.tvTokenLogInfo = tokenLogView

        val lastSyncView = findViewById<TextView>(R.id.tvLastSync)
        this.tvLastSync = lastSyncView
        val batteryView = findViewById<TextView>(R.id.tvBatteryInfo)
        this.tvBatteryInfo = batteryView
        val stayView = findViewById<TextView>(R.id.tvStayAndDirection)
        this.tvStayAndDirection = stayView

        val btnStartTracking = findViewById<Button>(R.id.btnStartTracking)
        val btnStopTracking = findViewById<Button>(R.id.btnStopTracking)

        // Pre-fill saved telemetry token if user previously pasted/verified one
        val savedTelemToken = getSavedTelemetryToken()
        if (savedTelemToken.isNotBlank()) {
            etToken.setText(savedTelemToken)
        }

        requestRequiredPermissionsIfNeeded()
        registerNetworkMonitor()
        checkServerStatusAsync()

        tvReceivedToken.text = "Enter ID first to generate token"
        refreshModeButtonsState(btnModeOffice, btnModeFamily)

        btnModeOffice?.setOnClickListener {
            handleModeSelection(
                targetMode = MODE_OFFICE,
                etDeviceId = etDeviceId,
                etToken = etToken,
                tvReceivedToken = tvReceivedToken,
                btnModeOffice = btnModeOffice,
                btnModeFamily = btnModeFamily
            )
        }

        btnModeFamily?.setOnClickListener {
            handleModeSelection(
                targetMode = MODE_HOME,
                etDeviceId = etDeviceId,
                etToken = etToken,
                tvReceivedToken = tvReceivedToken,
                btnModeOffice = btnModeOffice,
                btnModeFamily = btnModeFamily
            )
        }

        setDisconnectedState(
            detailText = "$systemName ($selectedMode) | Please enter the ID",
            systemName = systemName
        )
        updateBatteryAndInfo(batteryView, stayView)

        tvReceivedToken.setOnClickListener {
            val rawId = etDeviceId.text.toString().trim()
            if (!requireDeviceId(etDeviceId, systemName)) {
                return@setOnClickListener
            }
            if (isSessionActive || isTokenActivated) {
                tokenLogView.text = "Token Audit: Disconnect $activeSessionMode session first"
                return@setOnClickListener
            }
            generatedToken = generateLocalToken(rawId, selectedMode)
            tvReceivedToken.text = generatedToken
            tokenLogView.text = "Token Audit: New $selectedMode token ready"
        }

        btnPasteToken.setOnClickListener {
            val rawId = etDeviceId.text.toString().trim()
            if (!requireDeviceId(etDeviceId, systemName)) {
                return@setOnClickListener
            }
            if (isSessionActive || isTokenActivated) {
                tokenLogView.text = "Token Audit: Session active. Disconnect first to reset"
                return@setOnClickListener
            }

            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
            if (!clipText.isNullOrEmpty() && !usedTokens.contains(clipText)) {
                etToken.setText(clipText)
                saveTelemetryToken(clipText)
                tokenLogView.text = "Token Audit: Token pasted from clipboard"
                return@setOnClickListener
            }

            if (generatedToken.isBlank()) {
                generatedToken = generateLocalToken(rawId, selectedMode)
            }

            if (!usedTokens.contains(generatedToken)) {
                tvReceivedToken.text = generatedToken
                etToken.setText(generatedToken)
                tokenLogView.text = "Token Audit: $selectedMode token pasted"
            } else {
                generatedToken = generateLocalToken(rawId, selectedMode)
                tvReceivedToken.text = generatedToken
                etToken.setText(generatedToken)
                tokenLogView.text = "Token Audit: Fresh single-use $selectedMode token pasted"
            }
        }

        btnVerifyToken.setOnClickListener {
            val rawId = etDeviceId.text.toString().trim()
            if (!requireDeviceId(etDeviceId, systemName)) {
                return@setOnClickListener
            }

            if (isSessionActive && activeSessionMode != null && activeSessionMode != selectedMode) {
                Toast.makeText(
                    this,
                    "$activeSessionMode mode is locked. Disconnect first.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            val tokenValue = etToken.text.toString().trim()
            if (tokenValue.isEmpty()) {
                etToken.error = "Enter or paste token"
                tokenLogView.text = "Token Audit: Please enter or paste a token"
                return@setOnClickListener
            }
            etToken.error = null

            if (usedTokens.contains(tokenValue)) {
                etToken.text.clear()
                generatedToken = generateLocalToken(rawId, selectedMode)
                tvReceivedToken.text = generatedToken
                tokenLogView.text = "Token Audit: Already used. New token generated"
                return@setOnClickListener
            }

            saveTelemetryToken(tokenValue)
            usedTokens.add(tokenValue)
            activeToken = tokenValue
            isTokenActivated = true
            generatedToken = ""

            tvReceivedToken.text = "$systemName ($selectedMode) Token Ready"

            val currentTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            val label = resolveDisplayLabel(rawId, selectedMode)
            tvStatusDetail?.text = "$label | Token Verified"
            tokenLogView.text = "Token Audit: Verified at $currentTime ($selectedMode)"
            lastSyncView.text = "Last Sync: $currentTime"
            checkServerStatusAsync()
        }

        btnStartTracking.setOnClickListener {
            val rawId = etDeviceId.text.toString().trim()
            if (!requireDeviceId(etDeviceId, systemName)) {
                return@setOnClickListener
            }

            if (isSessionActive && activeSessionMode != null && activeSessionMode != selectedMode) {
                Toast.makeText(
                    this,
                    "$activeSessionMode is active and locked. Disconnect first to use $selectedMode.",
                    Toast.LENGTH_SHORT
                ).show()
                tokenLogView.text = "Mode Lock: Disconnect $activeSessionMode before switching to $selectedMode"
                return@setOnClickListener
            }

            val typedToken = etToken.text.toString().trim()
            if (typedToken.isNotEmpty()) {
                saveTelemetryToken(typedToken)
            }

            val currentTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

            if (!isTokenActivated || activeToken.isNullOrBlank()) {
                val chosenToken = if (typedToken.isNotEmpty()) typedToken else generateLocalToken(rawId, selectedMode)
                usedTokens.add(chosenToken)
                activeToken = chosenToken
                isTokenActivated = true
                generatedToken = ""
                tvReceivedToken.text = "$systemName ($selectedMode) Active Session Locked"
                tokenLogView.text = "Token Audit: Auto-activated at $currentTime ($selectedMode)"
            }

            isSessionActive = true
            activeSessionMode = selectedMode
            activeSessionId = rawId
            sessionStartMillis = System.currentTimeMillis()
            stationarySinceMillis = sessionStartMillis
            stopsCount = 0
            etDeviceId.isEnabled = false
            refreshModeButtonsState(btnModeOffice, btnModeFamily)

            startGpsUpdates()

            isConnectingState = true
            statusBanner?.setBackgroundColor(Color.parseColor("#EF6C00"))
            tvGpsStatus?.text = "GPS: CONNECTING ($selectedMode)..."
            tvStatusDetail?.text = "${resolveDisplayLabel(rawId, selectedMode)} | Connecting..."
            applyVisualState()

            try {
                val serviceIntent = Intent(this, LocationSyncService::class.java).apply {
                    putExtra("EXTRA_DEVICE_ID", rawId)
                    putExtra("EXTRA_USER_ID", rawId)
                    putExtra("EXTRA_TOKEN", activeToken)
                    putExtra("EXTRA_TELEMETRY_TOKEN", getEffectiveTelemetryToken())
                    putExtra("EXTRA_MODE", selectedMode.lowercase(Locale.US))
                    putExtra("EXTRA_SERVER_URL", DESKTOP_BASE_URL)
                    putExtra("EXTRA_STEPS_FROM_OFFICE", 0)
                    putExtra("EXTRA_DWELL_MINUTES", 0)
                    putExtra("EXTRA_STATUS", "moving")
                    putExtra("SYSTEM_NAME", systemName)
                    putExtra("TRACKING_MODE", selectedMode)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
            } catch (_: Exception) {
            }

            uiHandler.removeCallbacks(syncTicker)
            uiHandler.postDelayed({
                if (!isSessionActive) return@postDelayed
                isConnectingState = false
                captureAndProcessTelemetry()
                uiHandler.postDelayed(syncTicker, 5000L)
            }, 1200)
        }

        btnStopTracking.setOnClickListener {
            uiHandler.removeCallbacks(syncTicker)
            stopGpsUpdates()

            val sessionUser = activeSessionId ?: etDeviceId.text.toString().trim()
            val sessionTok = activeToken ?: ""
            val telemTok = getEffectiveTelemetryToken()
            val dwellMins = if (stationarySinceMillis > 0L) {
                ((System.currentTimeMillis() - stationarySinceMillis) / 60000L).coerceAtLeast(0L).toInt()
            } else {
                0
            }

            if (isSessionActive && sessionUser.isNotBlank()) {
                val nowShort = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
                val summary = JSONObject().apply {
                    put("total_stops", stopsCount)
                    put("dwell_minutes", dwellMins)
                    put("last_lat", lastKnownLocation?.latitude ?: 0.0)
                    put("last_lng", lastKnownLocation?.longitude ?: 0.0)
                    put("returned_at", nowShort)
                    put("status", "completed_auto_saved")
                }
                val returnPayload = JSONObject().apply {
                    put("user_id", sessionUser)
                    put("device_id", sessionUser)
                    put("token", sessionTok)
                    put("destination", "Main Depot / Return Zone")
                    put("auto_disconnected", true)
                    put("summary", summary)
                }
                Thread {
                    DesktopSyncClient.postBookerReturn(returnPayload, telemTok)
                }.start()
            }

            try {
                val returnIntent = Intent(this, LocationSyncService::class.java).apply {
                    action = "ACTION_BOOKER_RETURN"
                    putExtra("EXTRA_USER_ID", sessionUser)
                    putExtra("EXTRA_DEVICE_ID", sessionUser)
                    putExtra("EXTRA_TOKEN", sessionTok)
                    putExtra("EXTRA_TELEMETRY_TOKEN", telemTok)
                    putExtra("EXTRA_DESTINATION", "Main Depot / Return Zone")
                }
                startService(returnIntent)
                stopService(Intent(this, LocationSyncService::class.java))
            } catch (_: Exception) {
            }

            isSessionActive = false
            activeSessionMode = null
            activeSessionId = null
            isConnectingState = false
            activeToken = null
            isTokenActivated = false
            etDeviceId.isEnabled = true
            refreshModeButtonsState(btnModeOffice, btnModeFamily)

            val rawId = etDeviceId.text.toString().trim()
            if (rawId.isNotEmpty()) {
                generatedToken = generateLocalToken(rawId, selectedMode)
                tvReceivedToken.text = generatedToken
            } else {
                generatedToken = ""
                tvReceivedToken.text = "Enter ID first to generate token"
            }

            val detailText = if (rawId.isNotEmpty()) {
                "${resolveDisplayLabel(rawId, selectedMode)} | Disconnected - New Token Ready"
            } else {
                "$systemName ($selectedMode) | Please enter the ID"
            }

            setDisconnectedState(
                detailText = detailText,
                systemName = systemName
            )
        }
    }

    private fun getSavedTelemetryToken(): String {
        return try {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getString(KEY_TELEMETRY_TOKEN, "")?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private fun saveTelemetryToken(token: String) {
        try {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_TELEMETRY_TOKEN, token.trim()).apply()
        } catch (_: Exception) {
        }
    }

    private fun getEffectiveTelemetryToken(): String {
        val currentInput = findViewById<EditText?>(R.id.etToken)?.text?.toString()?.trim().orEmpty()
        if (currentInput.isNotEmpty()) return currentInput
        val saved = getSavedTelemetryToken()
        if (saved.isNotEmpty()) return saved
        return activeToken?.trim().orEmpty()
    }

    private fun startGpsUpdates() {
        val hasFine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFine && !hasCoarse) return

        try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            locationManager = lm

            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    val prev = lastKnownLocation
                    if (prev != null && prev.distanceTo(location) > 15f) {
                        stationarySinceMillis = System.currentTimeMillis()
                    } else if (prev != null) {
                        stopsCount += 1
                    }
                    lastKnownLocation = location
                    if (isSessionActive && !isConnectingState) {
                        updateTelemetryText()
                    }
                }

                @Deprecated("Deprecated in Android")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
                }

                override fun onProviderEnabled(provider: String) {
                }

                override fun onProviderDisabled(provider: String) {
                }
            }
            locationListener = listener

            if (hasFine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 4000L, 5f, listener)
                lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { lastKnownLocation = it }
            }
            if (hasCoarse && lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 4000L, 10f, listener)
                if (lastKnownLocation == null) {
                    lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.let { lastKnownLocation = it }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun stopGpsUpdates() {
        try {
            locationListener?.let { listener ->
                locationManager?.removeUpdates(listener)
            }
        } catch (_: Exception) {
        }
        locationListener = null
    }

    private fun captureAndProcessTelemetry() {
        val currentMode = activeSessionMode ?: selectedMode
        val currentId = activeSessionId ?: ""
        val now = Date()
        val nowTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(now)
        val shortTime = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(now)
        val batteryPct = getBatteryPercentage()
        val dwellMins = if (stationarySinceMillis > 0L) {
            ((System.currentTimeMillis() - stationarySinceMillis) / 60000L).coerceAtLeast(0L).toInt()
        } else {
            0
        }

        val record = JSONObject().apply {
            put("user_id", currentId)
            put("device_id", currentId)
            put("deviceId", currentId)
            put("mode", currentMode.lowercase(Locale.US))
            put("token", activeToken ?: "")
            put("lat", lastKnownLocation?.latitude ?: 0.0)
            put("lng", lastKnownLocation?.longitude ?: 0.0)
            put("bearing", lastKnownLocation?.bearing ?: 0f)
            put("dwell_minutes", dwellMins)
            put("status", if (dwellMins >= 2) "stopped" else "moving")
            put("battery", batteryPct)
            put("timestamp", nowTime)
            put("sync_time", shortTime)
        }

        enqueueOfflineRecord(record)
        flushOfflineQueueAsync(nowTime)
        updateTelemetryText()
        applyVisualState()
    }

    private fun checkServerStatusAsync() {
        Thread {
            val reachable = DesktopSyncClient.isServerReachable()
            runOnUiThread {
                isServerConnected = reachable
                if (isSessionActive && reachable) {
                    flushOfflineQueueAsync()
                }
                updateTelemetryText()
                applyVisualState()
            }
        }.start()
    }

    private fun flushOfflineQueueAsync(syncTimeLabel: String? = null) {
        val arr = getOfflineQueueArray()
        if (arr.length() == 0) {
            checkServerStatusAsync()
            return
        }

        val limit = minOf(SYNC_BATCH_SIZE, arr.length())
        val batch = JSONArray()
        for (i in 0 until limit) {
            batch.put(arr.get(i))
        }

        val remaining = JSONArray()
        for (i in limit until arr.length()) {
            remaining.put(arr.get(i))
        }

        val telemToken = getEffectiveTelemetryToken()

        Thread {
            val success = DesktopSyncClient.postBatch(batch, telemToken)
            runOnUiThread {
                isServerConnected = success
                if (success) {
                    saveOfflineQueueArray(remaining)
                    val timeText = syncTimeLabel
                        ?: SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                    tvLastSync?.text = "Last Sync: $timeText ($limit synced)"
                }
                updateTelemetryText()
                applyVisualState()
                if (success && remaining.length() > 0) {
                    uiHandler.postDelayed({ flushOfflineQueueAsync(syncTimeLabel) }, 300L)
                }
            }
        }.start()
    }

    private fun registerNetworkMonitor() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            connectivityManager = cm
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runOnUiThread {
                        checkServerStatusAsync()
                    }
                }

                override fun onLost(network: Network) {
                    runOnUiThread {
                        isServerConnected = false
                        updateTelemetryText()
                        applyVisualState()
                    }
                }
            }
            networkCallback = cb
            cm.registerDefaultNetworkCallback(cb)
        } catch (_: Exception) {
        }
    }

    private fun getOfflineQueueArray(): JSONArray {
        return try {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_OFFLINE_QUEUE, "[]") ?: "[]"
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun saveOfflineQueueArray(arr: JSONArray) {
        try {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_OFFLINE_QUEUE, arr.toString()).apply()
        } catch (_: Exception) {
        }
    }

    private fun enqueueOfflineRecord(record: JSONObject) {
        val arr = getOfflineQueueArray()
        arr.put(record)
        saveOfflineQueueArray(arr)
    }

    private fun getQueuedCount(): Int = getOfflineQueueArray().length()

    private fun getBatteryPercentage(): Int {
        return try {
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (level in 0..100) level else -1
        } catch (_: Exception) {
            -1
        }
    }

    private fun formatBearing(bearing: Float): String {
        val normalized = ((bearing % 360f) + 360f) % 360f
        return when {
            normalized >= 337.5f || normalized < 22.5f -> "North"
            normalized < 67.5f -> "North-East"
            normalized < 112.5f -> "East"
            normalized < 157.5f -> "South-East"
            normalized < 202.5f -> "South"
            normalized < 247.5f -> "South-West"
            normalized < 292.5f -> "West"
            else -> "North-West"
        }
    }

    private fun updateTelemetryText() {
        val modeName = activeSessionMode ?: selectedMode
        val level = getBatteryPercentage()
        val batteryText = if (level in 0..100) "$level%" else "--%"
        val queued = getQueuedCount()

        val dwellMins = if (stationarySinceMillis > 0L) {
            ((System.currentTimeMillis() - stationarySinceMillis) / 60000L).coerceAtLeast(0L)
        } else {
            0L
        }

        val loc = lastKnownLocation
        val gpsSummary = if (loc != null) {
            val dir = formatBearing(loc.bearing)
            "${String.format(Locale.US, "%.4f", loc.latitude)}, ${String.format(Locale.US, "%.4f", loc.longitude)} ($dir)"
        } else {
            "Waiting GPS ($modeName)"
        }

        tvBatteryInfo?.text = "Battery: $batteryText | Stay Log: Active"
        tvStayAndDirection?.text = if (queued > 0) {
            "Direction / Route: $gpsSummary | Queued: $queued | Dwell: ${dwellMins}m"
        } else {
            "Direction / Route: $gpsSummary | Dwell: ${dwellMins}m"
        }
    }

    private fun updateBatteryAndInfo(batteryView: TextView?, stayView: TextView?) {
        val level = getBatteryPercentage()
        val batteryText = if (level in 0..100) "$level%" else "--%"
        batteryView?.text = "Battery: $batteryText | Stay Log: Ready"
        stayView?.text = "Direction / Route: Standby"
    }

    private fun requireDeviceId(etDeviceId: EditText, systemName: String): Boolean {
        val idText = etDeviceId.text.toString().trim()
        if (idText.isEmpty()) {
            etDeviceId.error = "Enter ID"
            tvStatusDetail?.text = "$systemName ($selectedMode) | Please enter the ID"
            tvTokenLogInfo?.text = "Token Audit: Enter ID first"
            return false
        }
        etDeviceId.error = null
        return true
    }

    private fun resolveDisplayLabel(rawId: String, mode: String): String {
        val clean = rawId.trim()
        return if (clean.isEmpty()) mode else "$clean ($mode)"
    }

    private fun generateLocalToken(rawId: String, mode: String): String {
        val cleanId = rawId.uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "").take(10).ifEmpty { "USER" }
        val modeTag = mode.uppercase(Locale.US).take(4)
        val suffix = (1000..9999).random()
        val mid = (System.currentTimeMillis() % 1000000).toString().padStart(6, '0')
        return "SRK3-$cleanId-$modeTag-$mid-$suffix"
    }

    private fun setDisconnectedState(detailText: String, systemName: String) {
        stopSpin3D()
        stopRadarPulse()
        moveIconToBottom()
        ivRadarSignal?.visibility = View.INVISIBLE
        statusBanner?.setBackgroundColor(Color.parseColor("#B71C1C"))
        tvGpsStatus?.text = "GPS: DISCONNECTED ($selectedMode)"
        tvStatusDetail?.text = detailText
        tvTokenLogInfo?.text = "Token Audit: Ready ($systemName - $selectedMode)"
    }

    private fun requestRequiredPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) {
            try {
                permissionLauncher.launch(needed.toTypedArray())
            } catch (_: Exception) {
            }
        }
    }

    private fun handleModeSelection(
        targetMode: String,
        etDeviceId: EditText,
        etToken: EditText,
        tvReceivedToken: TextView,
        btnModeOffice: Button?,
        btnModeFamily: Button?
    ) {
        if (isSessionActive && activeSessionMode != null && activeSessionMode != targetMode) {
            Toast.makeText(
                this,
                "$activeSessionMode mode is active. Disconnect first to switch to $targetMode.",
                Toast.LENGTH_SHORT
            ).show()
            tvTokenLogInfo?.text = "Mode Lock: $activeSessionMode session active. Disconnect first."
            return
        }

        if (selectedMode != targetMode) {
            selectedMode = targetMode
            activeToken = null
            isTokenActivated = false
            etDeviceId.text.clear()
            generatedToken = ""
            tvReceivedToken.text = "Enter ID for $selectedMode to generate token"
            tvSelectedMode?.text = "Mode: $selectedMode"
            tvTokenLogInfo?.text = "Switched to $selectedMode mode. Enter ID & token."
        }
        refreshModeButtonsState(btnModeOffice, btnModeFamily)
    }

    private fun refreshModeButtonsState(btnModeOffice: Button?, btnModeFamily: Button?) {
        val lockSwitch = isSessionActive && activeSessionMode != null
        btnModeOffice?.isEnabled = !lockSwitch || activeSessionMode == MODE_OFFICE
        btnModeFamily?.isEnabled = !lockSwitch || activeSessionMode == MODE_HOME
        btnModeOffice?.alpha = if (btnModeOffice?.isEnabled == true) 1.0f else 0.4f
        btnModeFamily?.alpha = if (btnModeFamily?.isEnabled == true) 1.0f else 0.4f
        val modeLabel = if (lockSwitch) {
            "Mode: $activeSessionMode (LOCKED)"
        } else {
            "Mode: $selectedMode"
        }
        tvSelectedMode?.text = modeLabel
    }

    private fun applyVisualState() {
        val currentMode = activeSessionMode ?: selectedMode
        val currentId = activeSessionId ?: ""
        val label = if (currentId.isNotBlank()) resolveDisplayLabel(currentId, currentMode) else currentMode

        if (!isSessionActive) {
            stopSpin3D()
            stopRadarPulse()
            moveIconToBottom()
            ivRadarSignal?.visibility = View.INVISIBLE
            return
        }

        if (isConnectingState) {
            moveIconToBottom()
            startSpin3D()
            stopRadarPulse()
            ivRadarSignal?.visibility = View.INVISIBLE
            statusBanner?.setBackgroundColor(Color.parseColor("#EF6C00"))
            tvGpsStatus?.text = "GPS: CONNECTING ($currentMode)..."
            tvStatusDetail?.text = "$label | Establishing signal..."
            return
        }

        val queued = getQueuedCount()
        if (!isServerConnected) {
            stopSpin3D()
            moveIconToHeader()
            ivRadarSignal?.visibility = View.INVISIBLE
            stopRadarPulse()
            statusBanner?.setBackgroundColor(Color.parseColor("#37474F"))
            tvGpsStatus?.text = "GPS: OFFLINE BUFFER ($currentMode)"
            tvStatusDetail?.text = "$label | Saving locally ($queued queued)"
        } else {
            stopSpin3D()
            moveIconToHeader()
            ivRadarSignal?.visibility = View.VISIBLE
            startRadarPulse()
            statusBanner?.setBackgroundColor(Color.parseColor("#2E7D32"))
            tvGpsStatus?.text = "GPS: CONNECTED & TRACKING ($currentMode)"
            tvStatusDetail?.text = "$label | Synced with Desktop"
        }
    }

    private fun startSpin3D() {
        val target = ivArrowIcon ?: return
        if (spin3DAnimator?.isRunning == true) return
        spin3DAnimator?.cancel()
        spin3DAnimator = ObjectAnimator.ofFloat(target, View.ROTATION_Y, 0f, 360f).apply {
            duration = 900L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun stopSpin3D() {
        spin3DAnimator?.cancel()
        spin3DAnimator = null
        ivArrowIcon?.rotationY = 0f
    }

    private fun moveIconToHeader() {
        val target = ivArrowIcon ?: return
        val bannerHeight = statusBanner?.height ?: 0
        val targetTranslationY = if (bannerHeight > 0 && target.height > 0) {
            -(target.top - (bannerHeight / 2f) + (target.height / 2f)).coerceIn(-250f, 250f)
        } else {
            0f
        }
        target.animate()
            .translationY(targetTranslationY)
            .setDuration(400L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .start()
    }

    private fun moveIconToBottom() {
        val target = ivArrowIcon ?: return
        target.animate()
            .translationY(0f)
            .setDuration(350L)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .start()
    }

    private fun startRadarPulse() {
        val radar = ivRadarSignal ?: return
        if (radarPulseAnimator?.isRunning == true) return
        radarPulseAnimator?.cancel()
        radar.scaleX = 0.7f
        radar.scaleY = 0.7f
        radar.alpha = 0.9f
        val scaleX = ObjectAnimator.ofFloat(radar, View.SCALE_X, 0.7f, 1.6f).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
        }
        val scaleY = ObjectAnimator.ofFloat(radar, View.SCALE_Y, 0.7f, 1.6f).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
        }
        val alpha = ObjectAnimator.ofFloat(radar, View.ALPHA, 0.9f, 0.0f).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
        }
        radarPulseAnimator = AnimatorSet().apply {
            playTogether(scaleX, scaleY, alpha)
            start()
        }
    }

    private fun stopRadarPulse() {
        radarPulseAnimator?.cancel()
        radarPulseAnimator = null
        ivRadarSignal?.scaleX = 1f
        ivRadarSignal?.scaleY = 1f
        ivRadarSignal?.alpha = 0f
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(syncTicker)
        stopGpsUpdates()
        try {
            networkCallback?.let { connectivityManager?.unregisterNetworkCallback(it) }
        } catch (_: Exception) {
        }
        stopSpin3D()
        stopRadarPulse()
    }
}
