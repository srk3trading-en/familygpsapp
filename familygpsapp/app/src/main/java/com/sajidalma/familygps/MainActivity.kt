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
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.net.Network
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        const val MODE_OFFICE = "Office"
        const val MODE_PERSONAL = "Personal"

        const val ROLE_BOOKER = "Booker"
        const val ROLE_SUPPLIERS = "Suppliers"
        const val ROLE_VAN_SUPPLIERS = "Van Suppliers"
        const val ROLE_FAMILY = "Family"

        private const val PREFS_NAME = "srk_gps_offline_prefs"
        private const val KEY_OFFLINE_QUEUE = "offline_queue_json"
        private const val DESKTOP_BASE_URL = "http://192.168.1.3:8085"
        private const val DESKTOP_SYNC_URL = "$DESKTOP_BASE_URL/api/sync"
        private const val DESKTOP_BOOKER_RETURN_URL = "$DESKTOP_BASE_URL/api/booker_return"
        private const val DESKTOP_HOTLINE_ADMIN_URL = "$DESKTOP_BASE_URL/api/walkie/hotline-admin"
        private const val DESKTOP_CONFERENCE_LINK_URL = "$DESKTOP_BASE_URL/api/walkie/conference-link"
        private const val DESKTOP_INCOMING_POLL_URL = "$DESKTOP_BASE_URL/api/walkie/incoming"
        private const val DESKTOP_DISMISS_CALL_URL = "$DESKTOP_BASE_URL/api/walkie/dismiss-call"
        private const val DESKTOP_VOICE_CLIPS_URL = "$DESKTOP_BASE_URL/api/walkie/voice-clips"
        private const val DESKTOP_UPLOAD_CLIP_URL = "$DESKTOP_BASE_URL/api/walkie/upload-clip"
        private const val DESKTOP_WHATSAPP_ADMIN_URL = "$DESKTOP_BASE_URL/api/whatsapp/admin-connect"
        private const val DESKTOP_HEALTH_URL = "$DESKTOP_BASE_URL/health"
        private const val SYNC_BATCH_SIZE = 25
    }

    private object DesktopSyncClient {
        fun isServerReachable(timeoutMs: Int = 2500): Boolean {
            var conn: HttpURLConnection? = null
            return try {
                val url = URL(DESKTOP_HEALTH_URL)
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
                val payloadToSend = if (telemetryToken.isNotBlank()) {
                    val enriched = JSONArray()
                    for (i in 0 until records.length()) {
                        val item = records.optJSONObject(i)
                        if (item != null) {
                            val copy = JSONObject(item.toString())
                            if (copy.optString("telemetry_token").isBlank()) {
                                copy.put("telemetry_token", telemetryToken)
                            }
                            enriched.put(copy)
                        } else {
                            enriched.put(records.get(i))
                        }
                    }
                    enriched
                } else {
                    records
                }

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

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payloadToSend.toString())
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

        fun postBookerReturn(returnPayload: JSONObject, telemetryToken: String = "", timeoutMs: Int = 6000): Boolean {
            var conn: HttpURLConnection? = null
            return try {
                val bodyJson = JSONObject(returnPayload.toString()).apply {
                    if (telemetryToken.isNotBlank() && optString("telemetry_token").isBlank()) {
                        put("telemetry_token", telemetryToken)
                    }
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
                    writer.write(bodyJson.toString())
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

        fun postJsonEndpoint(endpoint: String, payload: JSONObject, timeoutMs: Int = 5000): Boolean {
            var conn: HttpURLConnection? = null
            return try {
                val url = URL(endpoint)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Connection", "close")
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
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

        fun uploadVoiceClip(
            audioFile: File,
            userId: String,
            mode: String,
            subRole: String,
            timeoutMs: Int = 10000
        ): Boolean {
            if (!audioFile.exists() || audioFile.length() == 0L) return false
            val boundary = "----SRKWalkieBoundary${System.currentTimeMillis()}"
            val lineEnd = "\r\n"
            val twoHyphens = "--"
            var conn: HttpURLConnection? = null
            return try {
                val url = URL(DESKTOP_UPLOAD_CLIP_URL)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    doInput = true
                    doOutput = true
                    useCaches = false
                    setRequestProperty("Connection", "Keep-Alive")
                    setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                }

                DataOutputStream(conn.outputStream).use { dos ->
                    fun writeField(name: String, value: String) {
                        dos.writeBytes("$twoHyphens$boundary$lineEnd")
                        dos.writeBytes("Content-Disposition: form-data; name=\"$name\"$lineEnd$lineEnd")
                        dos.writeBytes(value)
                        dos.writeBytes(lineEnd)
                    }

                    writeField("user_id", userId)
                    writeField("device_id", userId)
                    writeField("sender", userId)
                    writeField("target", "admin")
                    writeField("mode", mode.lowercase(Locale.US))
                    writeField("sub_role", subRole.lowercase(Locale.US))

                    dos.writeBytes("$twoHyphens$boundary$lineEnd")
                    dos.writeBytes(
                        "Content-Disposition: form-data; name=\"audio\"; filename=\"${audioFile.name}\"$lineEnd"
                    )
                    dos.writeBytes("Content-Type: audio/mp4$lineEnd$lineEnd")

                    FileInputStream(audioFile).use { fis ->
                        val buffer = ByteArray(4096)
                        var bytesRead = fis.read(buffer)
                        while (bytesRead != -1) {
                            dos.write(buffer, 0, bytesRead)
                            bytesRead = fis.read(buffer)
                        }
                    }
                    dos.writeBytes(lineEnd)
                    dos.writeBytes("$twoHyphens$boundary$twoHyphens$lineEnd")
                    dos.flush()
                }

                val code = conn.responseCode
                code in 200..299
            } catch (_: Exception) {
                false
            } finally {
                conn?.disconnect()
            }
        }

        fun pollIncomingCall(userId: String, timeoutMs: Int = 2500): JSONObject? {
            if (userId.isBlank()) return null
            var conn: HttpURLConnection? = null
            return try {
                val encodedUser = URLEncoder.encode(userId, "UTF-8")
                val url = URL("$DESKTOP_INCOMING_POLL_URL?user_id=$encodedUser")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Connection", "close")
                }
                val code = conn.responseCode
                if (code !in 200..299) return null
                val body = conn.inputStream?.let { input ->
                    BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
                }.orEmpty()
                if (body.isBlank()) return null
                val json = JSONObject(body)
                if (json.optBoolean("has_incoming", false) || json.has("caller")) {
                    json
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            } finally {
                conn?.disconnect()
            }
        }

        fun pollLatestVoiceClip(userId: String, timeoutMs: Int = 2500): JSONObject? {
            if (userId.isBlank()) return null
            var conn: HttpURLConnection? = null
            return try {
                val encodedUser = URLEncoder.encode(userId, "UTF-8")
                val url = URL("$DESKTOP_VOICE_CLIPS_URL?user_id=$encodedUser")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Connection", "close")
                }
                val code = conn.responseCode
                if (code !in 200..299) return null
                val body = conn.inputStream?.let { input ->
                    BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
                }.orEmpty()
                if (body.isBlank()) return null
                val json = JSONObject(body)
                if (json.has("clips") && json.optJSONArray("clips")?.length() ?: 0 > 0) {
                    json.optJSONArray("clips")?.optJSONObject(0)
                } else if (json.has("audio_url") || json.has("voice_url") || json.has("clip_url")) {
                    json
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            } finally {
                conn?.disconnect()
            }
        }
    }

    private var selectedMode: String = MODE_OFFICE
    private var selectedSubRole: String = ROLE_BOOKER
    private var activeSessionMode: String? = null
    private var activeSessionSubRole: String? = null
    private var activeSessionId: String? = null
    private var isSessionActive: Boolean = false
    private var isHotlineActive: Boolean = false
    private var isConferenceLinked: Boolean = false
    private var hasIncomingDesktopCall: Boolean = false
    private var isCallJoinedActive: Boolean = false
    private var isRecordingVoice: Boolean = false
    private var incomingCallerLabel: String = ""
    private var currentIncomingCallId: String = ""
    private var dismissedCallId: String = ""
    private var lastIncomingAlertKey: String = ""
    private var lastPlayedClipId: String = ""
    private var activeVoicePlayer: MediaPlayer? = null
    private var mediaRecorder: MediaRecorder? = null
    private var recordedAudioFile: File? = null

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

    private var btnModeOffice: Button? = null
    private var btnModePersonal: Button? = null
    private var subRoleContainer: LinearLayout? = null
    private var btnSubFamily: Button? = null
    private var btnSubBooker: Button? = null
    private var btnSubSuppliers: Button? = null
    private var btnSubVanSuppliers: Button? = null
    private var btnHotlineAdmin: Button? = null
    private var btnPlusConference: Button? = null
    private var incomingCallBar: LinearLayout? = null
    private var tvIncomingCallText: TextView? = null
    private var btnAcceptIncoming: Button? = null
    private var btnPushToTalk: Button? = null
    private var btnDismissIncoming: Button? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineOk = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseOk = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true
        if (!fineOk && !coarseOk) {
            tvTokenLogInfo?.text = "Permission Note: Location permission needed for GPS tracking"
        } else {
            tvTokenLogInfo?.text = if (micOk) {
                "Permission Ready: Location & Mic granted"
            } else {
                "Permission Ready: Location granted (Mic needed to talk)"
            }
            if (isSessionActive) {
                startGpsUpdates()
            }
        }
    }

    private val syncTicker = object : Runnable {
        override fun run() {
            if (!isSessionActive) return
            captureAndProcessTelemetry()
            pollIncomingDesktopCallAsync()
            pollLatestVoiceClipAsync()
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

        btnModeOffice = findViewById(R.id.btnModeOffice)
        btnModePersonal = findViewById(R.id.btnModeFamily)
        tvSelectedMode = findViewById(R.id.tvSelectedMode)

        btnModeOffice?.visibility = View.VISIBLE
        btnModePersonal?.visibility = View.VISIBLE
        btnModeOffice?.text = MODE_OFFICE
        btnModePersonal?.text = MODE_PERSONAL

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

        shrinkLayoutToFitOneScreen(
            etDeviceId = etDeviceId,
            etToken = etToken,
            btnPasteToken = btnPasteToken,
            btnVerifyToken = btnVerifyToken,
            btnStartTracking = btnStartTracking,
            btnStopTracking = btnStopTracking
        )

        injectRoleAndHotlineButtonsDirectlyBelowModeButtons(
            modeButtonView = btnModeOffice ?: tvSelectedMode,
            etDeviceId = etDeviceId,
            etToken = etToken,
            tvReceivedToken = tvReceivedToken
        )

        requestRequiredPermissionsIfNeeded()
        registerNetworkMonitor()
        checkServerStatusAsync()

        tvReceivedToken.text = "Enter ID first to generate token"
        refreshModeAndRoleButtons()

        btnModeOffice?.setOnClickListener {
            selectedSubRole = ROLE_BOOKER
            handleModeSelection(
                targetMode = MODE_OFFICE,
                etDeviceId = etDeviceId,
                etToken = etToken,
                tvReceivedToken = tvReceivedToken
            )
        }

        btnModePersonal?.setOnClickListener {
            selectedSubRole = ROLE_FAMILY
            handleModeSelection(
                targetMode = MODE_PERSONAL,
                etDeviceId = etDeviceId,
                etToken = etToken,
                tvReceivedToken = tvReceivedToken
            )
        }

        setDisconnectedState(
            detailText = "$systemName (${getCategoryDisplayText(selectedMode, selectedSubRole)}) | Please enter the ID",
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
            generatedToken = generateLocalToken(rawId, selectedMode, selectedSubRole)
            tvReceivedToken.text = generatedToken
            tokenLogView.text = "Token Audit: New ${getCategoryDisplayText(selectedMode, selectedSubRole)} token ready"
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

            if (generatedToken.isBlank()) {
                generatedToken = generateLocalToken(rawId, selectedMode, selectedSubRole)
            }

            if (!usedTokens.contains(generatedToken)) {
                tvReceivedToken.text = generatedToken
                etToken.setText(generatedToken)
                tokenLogView.text = "Token Audit: ${getCategoryDisplayText(selectedMode, selectedSubRole)} token pasted"
            } else {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clipText = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
                if (!clipText.isNullOrEmpty() && !usedTokens.contains(clipText)) {
                    etToken.setText(clipText)
                    tokenLogView.text = "Token Audit: Clipboard token pasted"
                } else {
                    generatedToken = generateLocalToken(rawId, selectedMode, selectedSubRole)
                    tvReceivedToken.text = generatedToken
                    etToken.setText(generatedToken)
                    tokenLogView.text = "Token Audit: Fresh single-use token pasted"
                }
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
                generatedToken = generateLocalToken(rawId, selectedMode, selectedSubRole)
                tvReceivedToken.text = generatedToken
                tokenLogView.text = "Token Audit: Already used. New token generated"
                return@setOnClickListener
            }

            usedTokens.add(tokenValue)
            activeToken = tokenValue
            isTokenActivated = true
            generatedToken = ""

            etToken.text.clear()
            tvReceivedToken.text = "$systemName (${getCategoryDisplayText(selectedMode, selectedSubRole)}) Token Ready"

            val currentTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            val label = resolveDisplayLabel(rawId, selectedMode, selectedSubRole)
            tvStatusDetail?.text = "$label | Token Verified"
            tokenLogView.text = "Token Audit: Verified at $currentTime"
            lastSyncView.text = "Last Sync: $currentTime"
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

            val currentTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

            if (!isTokenActivated || activeToken.isNullOrBlank()) {
                val freshToken = generateLocalToken(rawId, selectedMode, selectedSubRole)
                usedTokens.add(freshToken)
                activeToken = freshToken
                isTokenActivated = true
                generatedToken = ""
                etToken.text.clear()
                tvReceivedToken.text = "$systemName (${getCategoryDisplayText(selectedMode, selectedSubRole)}) Active Session Locked"
                tokenLogView.text = "Token Audit: Auto-activated at $currentTime"
            }

            isSessionActive = true
            activeSessionMode = selectedMode
            activeSessionSubRole = selectedSubRole
            activeSessionId = rawId
            lastIncomingAlertKey = ""
            dismissedCallId = ""
            currentIncomingCallId = ""
            lastPlayedClipId = ""
            sessionStartMillis = System.currentTimeMillis()
            stationarySinceMillis = sessionStartMillis
            stopsCount = 0
            etDeviceId.isEnabled = false
            refreshModeAndRoleButtons()

            connectWhatsAppToAdmin(
                userId = rawId,
                mode = selectedMode,
                subRole = selectedSubRole,
                token = activeToken ?: ""
            )

            startGpsUpdates()

            isConnectingState = true
            statusBanner?.setBackgroundColor(Color.parseColor("#EF6C00"))
            tvGpsStatus?.text = "GPS: CONNECTING (${getCategoryDisplayText(selectedMode, selectedSubRole)})..."
            tvStatusDetail?.text = "${resolveDisplayLabel(rawId, selectedMode, selectedSubRole)} | Connecting..."
            applyVisualState()

            try {
                val serviceIntent = Intent(this, LocationService::class.java).apply {
                    putExtra(LocationService.EXTRA_DEVICE_ID, rawId)
                    putExtra(LocationService.EXTRA_USER_ID, rawId)
                    putExtra(LocationService.EXTRA_TOKEN, activeToken)
                    putExtra("EXTRA_TELEMETRY_TOKEN", activeToken)
                    putExtra(LocationService.EXTRA_MODE, selectedMode.lowercase(Locale.US))
                    putExtra(LocationService.EXTRA_SUB_ROLE, selectedSubRole.lowercase(Locale.US))
                    putExtra(LocationService.EXTRA_ADMIN_ONLY, true)
                    putExtra(LocationService.EXTRA_STEPS_FROM_OFFICE, 0)
                    putExtra(LocationService.EXTRA_DWELL_MINUTES, 0)
                    putExtra(LocationService.EXTRA_STATUS, "moving")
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
                pollIncomingDesktopCallAsync()
                pollLatestVoiceClipAsync()
                uiHandler.postDelayed(syncTicker, 5000L)
            }, 1200)
        }

        btnStopTracking.setOnClickListener {
            uiHandler.removeCallbacks(syncTicker)
            stopGpsUpdates()
            stopRecordingAndUpload(discard = true)
            releaseVoicePlayer()

            val sessionUser = activeSessionId ?: etDeviceId.text.toString().trim()
            val sessionTok = activeToken ?: ""
            val sessionModeVal = activeSessionMode ?: selectedMode
            val sessionRoleVal = activeSessionSubRole ?: selectedSubRole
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
                    put("mode", sessionModeVal.lowercase(Locale.US))
                    put("sub_role", sessionRoleVal.lowercase(Locale.US))
                    put("token", sessionTok)
                    put("telemetry_token", sessionTok)
                    put("destination", "Main Depot / Return Zone")
                    put("auto_disconnected", true)
                    put("summary", summary)
                }
                Thread {
                    DesktopSyncClient.postBookerReturn(returnPayload, sessionTok)
                }.start()
            }

            try {
                val returnIntent = Intent(this, LocationService::class.java).apply {
                    action = LocationService.ACTION_BOOKER_RETURN
                    putExtra(LocationService.EXTRA_USER_ID, sessionUser)
                    putExtra(LocationService.EXTRA_DEVICE_ID, sessionUser)
                    putExtra(LocationService.EXTRA_MODE, sessionModeVal.lowercase(Locale.US))
                    putExtra(LocationService.EXTRA_SUB_ROLE, sessionRoleVal.lowercase(Locale.US))
                    putExtra(LocationService.EXTRA_TOKEN, sessionTok)
                    putExtra("EXTRA_TELEMETRY_TOKEN", sessionTok)
                    putExtra(LocationService.EXTRA_DESTINATION, "Main Depot / Return Zone")
                }
                startService(returnIntent)
                stopService(Intent(this, LocationService::class.java))
            } catch (_: Exception) {
            }

            isSessionActive = false
            isHotlineActive = false
            isConferenceLinked = false
            hasIncomingDesktopCall = false
            isCallJoinedActive = false
            isRecordingVoice = false
            incomingCallerLabel = ""
            currentIncomingCallId = ""
            dismissedCallId = ""
            lastIncomingAlertKey = ""
            lastPlayedClipId = ""
            activeSessionMode = null
            activeSessionSubRole = null
            activeSessionId = null
            isConnectingState = false
            activeToken = null
            isTokenActivated = false
            etToken.text.clear()
            etDeviceId.isEnabled = true
            refreshModeAndRoleButtons()

            val rawId = etDeviceId.text.toString().trim()
            if (rawId.isNotEmpty()) {
                generatedToken = generateLocalToken(rawId, selectedMode, selectedSubRole)
                tvReceivedToken.text = generatedToken
            } else {
                generatedToken = ""
                tvReceivedToken.text = "Enter ID first to generate token"
            }

            val detailText = if (rawId.isNotEmpty()) {
                "${resolveDisplayLabel(rawId, selectedMode, selectedSubRole)} | Disconnected - New Token Ready"
            } else {
                "$systemName (${getCategoryDisplayText(selectedMode, selectedSubRole)}) | Please enter the ID"
            }

            setDisconnectedState(
                detailText = detailText,
                systemName = systemName
            )
        }
    }

    private fun sendDismissCallToServer(callId: String) {
        val userId = activeSessionId ?: return
        val payload = JSONObject().apply {
            put("user_id", userId)
            put("device_id", userId)
            put("call_id", callId)
            put("action", "dismiss_call")
            put("status", "ended")
        }
        Thread {
            DesktopSyncClient.postJsonEndpoint(DESKTOP_DISMISS_CALL_URL, payload)
        }.start()
    }

    private fun boostSpeakerVolumes() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.mode = AudioManager.MODE_NORMAL
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = true

            val streams = listOf(
                AudioManager.STREAM_ALARM,
                AudioManager.STREAM_MUSIC,
                AudioManager.STREAM_RING
            )
            for (stream in streams) {
                val maxVol = audioManager.getStreamMaxVolume(stream)
                if (maxVol > 0) {
                    try {
                        audioManager.setStreamVolume(stream, maxVol, 0)
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun playIncomingBellTone() {
        Thread {
            var toneGen: ToneGenerator? = null
            try {
                boostSpeakerVolumes()
                toneGen = ToneGenerator(AudioManager.STREAM_ALARM, 100)
                repeat(3) {
                    toneGen.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 500)
                    Thread.sleep(580L)
                }
                toneGen.startTone(ToneGenerator.TONE_PROP_BEEP2, 600)
                Thread.sleep(650L)
            } catch (_: Exception) {
                try {
                    val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    val ringtone = RingtoneManager.getRingtone(applicationContext, uri)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        ringtone?.audioAttributes = AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    }
                    ringtone?.play()
                    Thread.sleep(1600L)
                    ringtone?.stop()
                } catch (_: Exception) {
                }
            } finally {
                try {
                    toneGen?.release()
                } catch (_: Exception) {
                }
            }
        }.start()
    }

    private fun playConnectedVoiceTone() {
        Thread {
            var toneGen: ToneGenerator? = null
            try {
                boostSpeakerVolumes()
                toneGen = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
                toneGen.startTone(ToneGenerator.TONE_PROP_ACK, 300)
                Thread.sleep(360L)
            } catch (_: Exception) {
            } finally {
                try {
                    toneGen?.release()
                } catch (_: Exception) {
                }
            }
        }.start()
    }

    private fun ensureMicPermission(): Boolean {
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            try {
                permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            } catch (_: Exception) {
            }
            tvTokenLogInfo?.text = "Mic permission required — allow and hold Talk button"
            return false
        }
        return true
    }

    private fun startVoiceRecording() {
        if (isRecordingVoice) return
        if (!ensureMicPermission()) return

        try {
            val outFile = File(cacheDir, "walkie_talk_${System.currentTimeMillis()}.m4a")
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }

            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64000)
                setAudioSamplingRate(22050)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }

            mediaRecorder = recorder
            recordedAudioFile = outFile
            isRecordingVoice = true
            tvTokenLogInfo?.text = "Recording voice... release Talk to send to Admin"
            refreshModeAndRoleButtons()
        } catch (_: Exception) {
            isRecordingVoice = false
            mediaRecorder = null
            recordedAudioFile = null
            tvTokenLogInfo?.text = "Mic start failed — check microphone permission"
            refreshModeAndRoleButtons()
        }
    }

    private fun stopRecordingAndUpload(discard: Boolean = false) {
        val recorder = mediaRecorder
        val file = recordedAudioFile
        mediaRecorder = null
        recordedAudioFile = null
        val wasRecording = isRecordingVoice
        isRecordingVoice = false

        if (recorder != null) {
            try {
                recorder.stop()
            } catch (_: Exception) {
            }
            try {
                recorder.reset()
                recorder.release()
            } catch (_: Exception) {
            }
        }

        if (!wasRecording || file == null) {
            refreshModeAndRoleButtons()
            return
        }

        if (discard || !file.exists() || file.length() < 200L) {
            try {
                file.delete()
            } catch (_: Exception) {
            }
            refreshModeAndRoleButtons()
            return
        }

        val senderId = activeSessionId ?: "Aiman"
        val modeVal = activeSessionMode ?: selectedMode
        val roleVal = activeSessionSubRole ?: selectedSubRole

        tvTokenLogInfo?.text = "Sending voice message to Admin..."
        refreshModeAndRoleButtons()

        Thread {
            val sent = DesktopSyncClient.uploadVoiceClip(file, senderId, modeVal, roleVal)
            try {
                file.delete()
            } catch (_: Exception) {
            }
            runOnUiThread {
                tvTokenLogInfo?.text = if (sent) {
                    "Voice clip sent to Admin ($senderId)"
                } else {
                    "Voice upload failed — check server /api/walkie/upload-clip"
                }
            }
        }.start()
    }

    private fun playVoiceClipUrl(rawUrl: String, senderLabel: String) {
        if (rawUrl.isBlank()) return
        val fullUrl = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
            rawUrl
        } else {
            val cleanPath = if (rawUrl.startsWith("/")) rawUrl else "/$rawUrl"
            "$DESKTOP_BASE_URL$cleanPath"
        }

        runOnUiThread {
            releaseVoicePlayer()
            boostSpeakerVolumes()
            try {
                val mp = MediaPlayer().apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        setAudioStreamType(AudioManager.STREAM_MUSIC)
                    }
                    setDataSource(fullUrl)
                    setOnPreparedListener { player ->
                        player.start()
                        tvTokenLogInfo?.text = "Playing Voice Clip from $senderLabel"
                    }
                    setOnCompletionListener {
                        releaseVoicePlayer()
                    }
                    setOnErrorListener { _, _, _ ->
                        releaseVoicePlayer()
                        true
                    }
                    prepareAsync()
                }
                activeVoicePlayer = mp
            } catch (_: Exception) {
                releaseVoicePlayer()
            }
        }
    }

    private fun releaseVoicePlayer() {
        try {
            activeVoicePlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            activeVoicePlayer?.release()
        } catch (_: Exception) {
        }
        activeVoicePlayer = null
    }

    private fun shrinkLayoutToFitOneScreen(
        etDeviceId: EditText,
        etToken: EditText,
        btnPasteToken: Button,
        btnVerifyToken: Button,
        btnStartTracking: Button,
        btnStopTracking: Button
    ) {
        val rootView = findViewById<View?>(android.R.id.content) as? ViewGroup ?: return
        compactViewTree(rootView)

        statusBanner?.minimumHeight = dp(44)
        statusBanner?.setPadding(dp(8), dp(5), dp(8), dp(5))
        tvGpsStatus?.textSize = 12f
        tvStatusDetail?.textSize = 10f
        ivArrowIcon?.layoutParams?.let { lp ->
            lp.width = dp(26)
            lp.height = dp(26)
            ivArrowIcon?.layoutParams = lp
        }

        btnModeOffice?.minimumHeight = dp(32)
        btnModePersonal?.minimumHeight = dp(32)
        btnModeOffice?.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnModePersonal?.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnModeOffice?.textSize = 11f
        btnModePersonal?.textSize = 11f

        etDeviceId.minHeight = dp(32)
        etDeviceId.setPadding(dp(6), dp(3), dp(6), dp(3))
        etDeviceId.textSize = 11f

        etToken.minHeight = dp(32)
        etToken.setPadding(dp(6), dp(3), dp(6), dp(3))
        etToken.textSize = 11f

        btnPasteToken.minimumHeight = dp(32)
        btnPasteToken.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnPasteToken.textSize = 10f

        btnVerifyToken.minimumHeight = dp(32)
        btnVerifyToken.setPadding(dp(6), dp(2), dp(6), dp(2))
        btnVerifyToken.textSize = 10f

        tvTokenLogInfo?.textSize = 10f
        tvLastSync?.textSize = 10f
        tvBatteryInfo?.textSize = 10f
        tvStayAndDirection?.textSize = 10f

        btnStartTracking.minimumHeight = dp(36)
        btnStartTracking.setPadding(dp(8), dp(3), dp(8), dp(3))
        btnStartTracking.textSize = 11f

        btnStopTracking.minimumHeight = dp(36)
        btnStopTracking.setPadding(dp(8), dp(3), dp(8), dp(3))
        btnStopTracking.textSize = 11f
    }

    private fun compactViewTree(view: View) {
        if (view is ScrollView) {
            view.setPadding(dp(5), dp(3), dp(5), dp(3))
        }
        val lp = view.layoutParams
        if (lp is ViewGroup.MarginLayoutParams) {
            lp.topMargin = minOf(lp.topMargin, dp(2))
            lp.bottomMargin = minOf(lp.bottomMargin, dp(2))
            view.layoutParams = lp
        }
        if (view is LinearLayout && view !== statusBanner) {
            view.setPadding(
                minOf(view.paddingLeft, dp(5)),
                minOf(view.paddingTop, dp(3)),
                minOf(view.paddingRight, dp(5)),
                minOf(view.paddingBottom, dp(3))
            )
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                compactViewTree(view.getChildAt(i))
            }
        }
    }

    private fun injectRoleAndHotlineButtonsDirectlyBelowModeButtons(
        modeButtonView: View?,
        etDeviceId: EditText,
        etToken: EditText,
        tvReceivedToken: TextView
    ) {
        val modeRowGroup = modeButtonView?.parent as? ViewGroup ?: return
        val outerParent = modeRowGroup.parent as? ViewGroup ?: return
        val modeRowIndex = outerParent.indexOfChild(modeRowGroup)
        val insertIndex = if (modeRowIndex >= 0) modeRowIndex + 1 else outerParent.childCount

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(3)
                bottomMargin = dp(3)
            }
        }
        subRoleContainer = container

        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val familyBtn = createCompactSubRoleButton(ROLE_FAMILY) {
            selectedSubRole = ROLE_FAMILY
            onRoleButtonPressed(etDeviceId, etToken, tvReceivedToken)
        }
        val bookerBtn = createCompactSubRoleButton(ROLE_BOOKER) {
            selectedSubRole = ROLE_BOOKER
            onRoleButtonPressed(etDeviceId, etToken, tvReceivedToken)
        }
        val suppliersBtn = createCompactSubRoleButton(ROLE_SUPPLIERS) {
            selectedSubRole = ROLE_SUPPLIERS
            onRoleButtonPressed(etDeviceId, etToken, tvReceivedToken)
        }
        val vanSuppliersBtn = createCompactSubRoleButton("Van") {
            selectedSubRole = ROLE_VAN_SUPPLIERS
            onRoleButtonPressed(etDeviceId, etToken, tvReceivedToken)
        }

        btnSubFamily = familyBtn
        btnSubBooker = bookerBtn
        btnSubSuppliers = suppliersBtn
        btnSubVanSuppliers = vanSuppliersBtn

        subRow.addView(familyBtn)
        subRow.addView(bookerBtn)
        subRow.addView(suppliersBtn)
        subRow.addView(vanSuppliersBtn)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(3)
            }
        }

        val hotlineBtn = Button(this).apply {
            text = "Hotline -> Admin"
            textSize = 11f
            setAllCaps(false)
            minimumHeight = dp(30)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1565C0"))
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginEnd = dp(4)
            }
            setOnClickListener {
                triggerDirectHotlineToAdmin(etDeviceId)
            }
        }
        btnHotlineAdmin = hotlineBtn

        val plusBtn = Button(this).apply {
            text = "+"
            textSize = 13f
            setAllCaps(false)
            minimumHeight = dp(30)
            minimumWidth = dp(40)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2E7D32"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                triggerConferencePlusLink(etDeviceId)
            }
        }
        btnPlusConference = plusBtn

        actionRow.addView(hotlineBtn)
        actionRow.addView(plusBtn)

        val incomingBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#FFF8E1"))
            setPadding(dp(6), dp(3), dp(6), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(3)
            }
        }
        incomingCallBar = incomingBar

        val incomingTv = TextView(this).apply {
            text = "Incoming Call from Admin"
            textSize = 10f
            setTextColor(Color.parseColor("#BF360C"))
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        tvIncomingCallText = incomingTv

        val acceptBtn = Button(this).apply {
            text = "Join"
            textSize = 10f
            setAllCaps(false)
            minimumHeight = dp(26)
            setPadding(dp(6), dp(1), dp(6), dp(1))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2E7D32"))
            setOnClickListener {
                val callerNow = incomingCallerLabel.ifBlank { "Admin" }
                hasIncomingDesktopCall = false
                isCallJoinedActive = true
                isHotlineActive = true
                playConnectedVoiceTone()
                tvTokenLogInfo?.text = "Call connected with $callerNow — hold Talk to speak"
                refreshModeAndRoleButtons()
                pollLatestVoiceClipAsync()
            }
        }
        btnAcceptIncoming = acceptBtn

        val pttBtn = Button(this).apply {
            text = "Hold Talk"
            textSize = 10f
            setAllCaps(false)
            minimumHeight = dp(26)
            setPadding(dp(8), dp(1), dp(8), dp(1))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1565C0"))
            visibility = View.GONE
            setOnTouchListener { view, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startVoiceRecording()
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        stopRecordingAndUpload(discard = false)
                        view.performClick()
                        true
                    }
                    else -> false
                }
            }
        }
        btnPushToTalk = pttBtn

        val dismissBtn = Button(this).apply {
            text = "Close"
            textSize = 10f
            setAllCaps(false)
            minimumHeight = dp(26)
            setPadding(dp(6), dp(1), dp(6), dp(1))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#C62828"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
            }
            setOnClickListener {
                val callToEnd = currentIncomingCallId.ifBlank { lastIncomingAlertKey }
                if (callToEnd.isNotBlank()) {
                    dismissedCallId = callToEnd
                }
                hasIncomingDesktopCall = false
                isCallJoinedActive = false
                isHotlineActive = false
                incomingCallerLabel = ""
                currentIncomingCallId = ""
                lastIncomingAlertKey = ""
                stopRecordingAndUpload(discard = true)
                releaseVoicePlayer()
                sendDismissCallToServer(callToEnd)
                tvTokenLogInfo?.text = "Line disconnected & call cleared"
                refreshModeAndRoleButtons()
            }
        }
        btnDismissIncoming = dismissBtn

        incomingBar.addView(incomingTv)
        incomingBar.addView(acceptBtn)
        incomingBar.addView(pttBtn)
        incomingBar.addView(dismissBtn)

        container.addView(subRow)
        container.addView(actionRow)
        container.addView(incomingBar)
        outerParent.addView(container, insertIndex.coerceAtMost(outerParent.childCount))
    }

    private fun createCompactSubRoleButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 10f
            setAllCaps(false)
            minimumHeight = dp(28)
            setPadding(dp(2), dp(2), dp(2), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun onRoleButtonPressed(
        etDeviceId: EditText,
        etToken: EditText,
        tvReceivedToken: TextView
    ) {
        if (isSessionActive) {
            Toast.makeText(
                this,
                "Active session locked (${getCategoryDisplayText(activeSessionMode ?: selectedMode, activeSessionSubRole ?: selectedSubRole)}). Disconnect first.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        activeToken = null
        isTokenActivated = false
        etToken.text.clear()
        generatedToken = ""
        val idVal = etDeviceId.text.toString().trim()
        if (idVal.isNotEmpty()) {
            generatedToken = generateLocalToken(idVal, selectedMode, selectedSubRole)
            tvReceivedToken.text = generatedToken
        } else {
            tvReceivedToken.text = "Enter ID for ${getCategoryDisplayText(selectedMode, selectedSubRole)} to generate token"
        }
        tvTokenLogInfo?.text = "Selected: ${getCategoryDisplayText(selectedMode, selectedSubRole)}"
        refreshModeAndRoleButtons()
    }

    private fun triggerDirectHotlineToAdmin(etDeviceId: EditText) {
        val idVal = activeSessionId ?: etDeviceId.text.toString().trim()
        if (idVal.isEmpty()) {
            etDeviceId.error = "Enter ID first"
            tvTokenLogInfo?.text = "Hotline: Enter ID for direct Admin call"
            return
        }
        etDeviceId.error = null

        val modeVal = activeSessionMode ?: selectedMode
        val roleVal = activeSessionSubRole ?: selectedSubRole
        val tokVal = activeToken ?: ""
        isHotlineActive = !isHotlineActive
        isCallJoinedActive = isHotlineActive
        if (isHotlineActive) {
            playConnectedVoiceTone()
        } else {
            stopRecordingAndUpload(discard = true)
            sendDismissCallToServer(currentIncomingCallId)
        }

        val payload = JSONObject().apply {
            put("user_id", idVal)
            put("device_id", idVal)
            put("mode", modeVal.lowercase(Locale.US))
            put("sub_role", roleVal.lowercase(Locale.US))
            put("token", tokVal)
            put("server_ip", "192.168.1.3")
            put("server_port", 8085)
            put("channel", "walkie_hotline")
            put("route", "direct_admin_hotline")
            put("requires_user_selection", false)
            put("call_state", if (isHotlineActive) "hotline_connected" else "hotline_standby")
            put("target", "admin_only")
            put("admin_only", true)
        }

        val statusMsg = if (isHotlineActive) {
            "Hotline: Direct Admin call active ($idVal) — hold Talk to speak"
        } else {
            "Hotline: Direct Admin call ended ($idVal)"
        }
        tvTokenLogInfo?.text = statusMsg
        refreshModeAndRoleButtons()

        Thread {
            val ok = DesktopSyncClient.postJsonEndpoint(DESKTOP_HOTLINE_ADMIN_URL, payload)
            runOnUiThread {
                tvTokenLogInfo?.text = if (ok) {
                    "$statusMsg [Admin Connected]"
                } else {
                    "$statusMsg [Server Check]"
                }
            }
        }.start()
    }

    private fun triggerConferencePlusLink(etDeviceId: EditText) {
        val idVal = activeSessionId ?: etDeviceId.text.toString().trim()
        if (idVal.isEmpty()) {
            etDeviceId.error = "Enter ID first"
            tvTokenLogInfo?.text = "Conference (+): Enter ID first"
            return
        }
        etDeviceId.error = null

        val modeVal = activeSessionMode ?: selectedMode
        val roleVal = activeSessionSubRole ?: selectedSubRole
        val tokVal = activeToken ?: ""
        isConferenceLinked = !isConferenceLinked

        val payload = JSONObject().apply {
            put("user_id", idVal)
            put("device_id", idVal)
            put("mode", modeVal.lowercase(Locale.US))
            put("sub_role", roleVal.lowercase(Locale.US))
            put("token", tokVal)
            put("server_ip", "192.168.1.3")
            put("server_port", 8085)
            put("channel", "walkie_conference")
            put("action", if (isConferenceLinked) "add_peer_conference" else "leave_peer_conference")
            put("conference_active", isConferenceLinked)
            put("peer_groups", JSONArray(listOf("booker", "suppliers", "van_suppliers")))
        }

        val statusMsg = if (isConferenceLinked) {
            "Conference (+): Peer link active for $idVal ($roleVal)"
        } else {
            "Conference (+): Peer link closed for $idVal"
        }
        tvTokenLogInfo?.text = statusMsg
        refreshModeAndRoleButtons()

        Thread {
            DesktopSyncClient.postJsonEndpoint(DESKTOP_CONFERENCE_LINK_URL, payload)
        }.start()
    }

    private fun pollIncomingDesktopCallAsync() {
        val idVal = activeSessionId ?: return
        Thread {
            val incoming = DesktopSyncClient.pollIncomingCall(idVal)
            runOnUiThread {
                if (!isSessionActive) return@runOnUiThread
                if (incoming != null) {
                    val caller = incoming.optString("caller").ifBlank {
                        incoming.optString("from").ifBlank { "Admin Desk" }
                    }
                    val callType = incoming.optString("type").ifBlank { "Hotline / Walkie" }
                    val callId = incoming.optString("call_id").ifBlank {
                        incoming.optString("timestamp").ifBlank { "$caller|$callType" }
                    }
                    if (callId == dismissedCallId && !isCallJoinedActive) {
                        hasIncomingDesktopCall = false
                        refreshModeAndRoleButtons()
                        return@runOnUiThread
                    }
                    currentIncomingCallId = callId
                    hasIncomingDesktopCall = true
                    incomingCallerLabel = "$caller ($callType)"
                    if (!isCallJoinedActive) {
                        tvIncomingCallText?.text = "Incoming: $incomingCallerLabel"
                    }

                    if (callId != lastIncomingAlertKey) {
                        lastIncomingAlertKey = callId
                        playIncomingBellTone()
                    }
                } else {
                    hasIncomingDesktopCall = false
                    currentIncomingCallId = ""
                    if (!isCallJoinedActive) {
                        incomingCallerLabel = ""
                    }
                    lastIncomingAlertKey = ""
                }
                refreshModeAndRoleButtons()
            }
        }.start()
    }

    private fun pollLatestVoiceClipAsync() {
        val idVal = activeSessionId ?: return
        Thread {
            val clip = DesktopSyncClient.pollLatestVoiceClip(idVal) ?: return@Thread
            val clipId = clip.optString("id").ifBlank {
                clip.optString("clip_id").ifBlank {
                    clip.optString("timestamp").ifBlank {
                        clip.optString("audio_url").ifBlank {
                            clip.optString("voice_url").ifBlank { clip.optString("clip_url") }
                        }
                    }
                }
            }
            val audioUrl = clip.optString("audio_url").ifBlank {
                clip.optString("voice_url").ifBlank { clip.optString("clip_url") }
            }
            val sender = clip.optString("caller").ifBlank {
                clip.optString("from").ifBlank { "Admin" }
            }
            if (clipId.isNotBlank() && clipId != lastPlayedClipId && audioUrl.isNotBlank()) {
                lastPlayedClipId = clipId
                playVoiceClipUrl(audioUrl, sender)
            }
        }.start()
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    private fun connectWhatsAppToAdmin(
        userId: String,
        mode: String,
        subRole: String,
        token: String
    ) {
        val payload = JSONObject().apply {
            put("user_id", userId)
            put("device_id", userId)
            put("mode", mode.lowercase(Locale.US))
            put("sub_role", subRole.lowercase(Locale.US))
            put("token", token)
            put("server_ip", "192.168.1.3")
            put("server_port", 8085)
            put("target", "admin_only")
            put("admin_only", true)
            put("whatsapp_target", "admin")
        }

        Thread {
            DesktopSyncClient.postJsonEndpoint(DESKTOP_WHATSAPP_ADMIN_URL, payload)
        }.start()
    }

    private fun getCategoryDisplayText(mode: String, subRole: String): String {
        return if (mode == MODE_PERSONAL) {
            "Personal / $subRole"
        } else {
            "Office / $subRole"
        }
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
        val currentRole = activeSessionSubRole ?: selectedSubRole
        val currentId = activeSessionId ?: ""
        val currentTok = activeToken ?: ""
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
            put("sub_role", currentRole.lowercase(Locale.US))
            put("admin_target", "admin_only")
            put("token", currentTok)
            put("telemetry_token", currentTok)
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

        val tokenToSend = activeToken ?: ""

        Thread {
            val success = DesktopSyncClient.postBatch(batch, tokenToSend)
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
        val roleName = activeSessionSubRole ?: selectedSubRole
        val catLabel = getCategoryDisplayText(modeName, roleName)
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
            "Waiting GPS ($catLabel)"
        }

        tvBatteryInfo?.text = "Battery: $batteryText | Hotline -> Admin"
        tvStayAndDirection?.text = if (queued > 0) {
            "Direction / Route: $gpsSummary | Queued: $queued | Dwell: ${dwellMins}m"
        } else {
            "Direction / Route: $gpsSummary | Dwell: ${dwellMins}m"
        }
    }

    private fun updateBatteryAndInfo(batteryView: TextView?, stayView: TextView?) {
        val level = getBatteryPercentage()
        val batteryText = if (level in 0..100) "$level%" else "--%"
        batteryView?.text = "Battery: $batteryText | Hotline -> Admin"
        stayView?.text = "Direction / Route: Standby"
    }

    private fun requireDeviceId(etDeviceId: EditText, systemName: String): Boolean {
        val idText = etDeviceId.text.toString().trim()
        if (idText.isEmpty()) {
            etDeviceId.error = "Enter ID"
            tvStatusDetail?.text = "$systemName (${getCategoryDisplayText(selectedMode, selectedSubRole)}) | Please enter the ID"
            tvTokenLogInfo?.text = "Token Audit: Enter ID first"
            return false
        }
        etDeviceId.error = null
        return true
    }

    private fun resolveDisplayLabel(rawId: String, mode: String, subRole: String): String {
        val clean = rawId.trim()
        val cat = getCategoryDisplayText(mode, subRole)
        return if (clean.isEmpty()) cat else "$clean ($cat)"
    }

    private fun generateLocalToken(rawId: String, mode: String, subRole: String): String {
        val cleanId = rawId.uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "").take(8).ifEmpty { "USER" }
        val modeTag = if (mode == MODE_PERSONAL) "PERS" else "OFFC"
        val roleTag = subRole.uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "").take(4)
        val suffix = (1000..9999).random()
        val mid = (System.currentTimeMillis() % 1000000).toString().padStart(6, '0')
        return "SRK3-$cleanId-$modeTag-$roleTag-$mid-$suffix"
    }

    private fun setDisconnectedState(detailText: String, systemName: String) {
        stopSpin3D()
        stopRadarPulse()
        moveIconToBottom()
        ivRadarSignal?.visibility = View.INVISIBLE
        statusBanner?.setBackgroundColor(Color.parseColor("#B71C1C"))
        tvGpsStatus?.text = "GPS: DISCONNECTED (${getCategoryDisplayText(selectedMode, selectedSubRole)})"
        tvStatusDetail?.text = detailText
        tvTokenLogInfo?.text = "Token Audit: Ready ($systemName - ${getCategoryDisplayText(selectedMode, selectedSubRole)})"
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
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.RECORD_AUDIO)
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
        tvReceivedToken: TextView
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
            selectedSubRole = if (targetMode == MODE_PERSONAL) ROLE_FAMILY else ROLE_BOOKER
            activeToken = null
            isTokenActivated = false
            etToken.text.clear()
            etDeviceId.text.clear()
            generatedToken = ""
            tvReceivedToken.text = "Enter ID for ${getCategoryDisplayText(selectedMode, selectedSubRole)} to generate token"
            tvTokenLogInfo?.text = "Switched to ${getCategoryDisplayText(selectedMode, selectedSubRole)}. Enter ID & token."
        }
        refreshModeAndRoleButtons()
    }

    private fun refreshModeAndRoleButtons() {
        val lockSwitch = isSessionActive && activeSessionMode != null
        val dispMode = activeSessionMode ?: selectedMode
        val dispRole = activeSessionSubRole ?: selectedSubRole

        btnModeOffice?.isEnabled = !lockSwitch || activeSessionMode == MODE_OFFICE
        btnModePersonal?.isEnabled = !lockSwitch || activeSessionMode == MODE_PERSONAL
        btnModeOffice?.alpha = if (btnModeOffice?.isEnabled == true) 1.0f else 0.4f
        btnModePersonal?.alpha = if (btnModePersonal?.isEnabled == true) 1.0f else 0.4f

        btnModeOffice?.setBackgroundColor(
            if (dispMode == MODE_OFFICE) Color.parseColor("#1B5E20") else Color.parseColor("#455A64")
        )
        btnModeOffice?.setTextColor(Color.WHITE)

        btnModePersonal?.setBackgroundColor(
            if (dispMode == MODE_PERSONAL) Color.parseColor("#0D47A1") else Color.parseColor("#455A64")
        )
        btnModePersonal?.setTextColor(Color.WHITE)

        val isPersonalActive = dispMode == MODE_PERSONAL
        btnSubFamily?.visibility = if (isPersonalActive) View.VISIBLE else View.GONE
        btnSubBooker?.visibility = if (!isPersonalActive) View.VISIBLE else View.GONE
        btnSubSuppliers?.visibility = if (!isPersonalActive) View.VISIBLE else View.GONE
        btnSubVanSuppliers?.visibility = if (!isPersonalActive) View.VISIBLE else View.GONE

        val roleButtons = listOf(
            btnSubFamily to ROLE_FAMILY,
            btnSubBooker to ROLE_BOOKER,
            btnSubSuppliers to ROLE_SUPPLIERS,
            btnSubVanSuppliers to ROLE_VAN_SUPPLIERS
        )
        for ((btn, roleName) in roleButtons) {
            btn?.isEnabled = !lockSwitch || dispRole == roleName
            btn?.alpha = if (btn?.isEnabled == true) 1.0f else 0.4f
            btn?.setBackgroundColor(
                if (dispRole == roleName) Color.parseColor("#2E7D32") else Color.parseColor("#CFD8DC")
            )
            btn?.setTextColor(
                if (dispRole == roleName) Color.WHITE else Color.parseColor("#102027")
            )
        }

        btnHotlineAdmin?.text = if (isHotlineActive) {
            "Hotline: ADMIN ACTIVE (Tap to End)"
        } else {
            "Hotline -> Admin"
        }
        btnHotlineAdmin?.setBackgroundColor(
            if (isHotlineActive) Color.parseColor("#C62828") else Color.parseColor("#1565C0")
        )

        btnPlusConference?.setBackgroundColor(
            if (isConferenceLinked) Color.parseColor("#EF6C00") else Color.parseColor("#2E7D32")
        )

        val showCallBar = hasIncomingDesktopCall || isCallJoinedActive
        incomingCallBar?.visibility = if (showCallBar) View.VISIBLE else View.GONE
        btnAcceptIncoming?.visibility = if (hasIncomingDesktopCall && !isCallJoinedActive) View.VISIBLE else View.GONE
        btnPushToTalk?.visibility = if (isCallJoinedActive) View.VISIBLE else View.GONE

        if (isCallJoinedActive) {
            tvIncomingCallText?.text = if (isRecordingVoice) {
                "Recording... release to send"
            } else {
                "Live: ${incomingCallerLabel.ifBlank { "Admin" }}"
            }
        }

        btnPushToTalk?.text = if (isRecordingVoice) "Speaking..." else "Hold Talk"
        btnPushToTalk?.setBackgroundColor(
            if (isRecordingVoice) Color.parseColor("#C62828") else Color.parseColor("#1565C0")
        )

        val catText = getCategoryDisplayText(dispMode, dispRole)
        tvSelectedMode?.text = if (lockSwitch) "$catText (LOCKED)" else catText
    }

    private fun applyVisualState() {
        val currentMode = activeSessionMode ?: selectedMode
        val currentRole = activeSessionSubRole ?: selectedSubRole
        val catLabel = getCategoryDisplayText(currentMode, currentRole)
        val currentId = activeSessionId ?: ""
        val label = if (currentId.isNotBlank()) resolveDisplayLabel(currentId, currentMode, currentRole) else catLabel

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
            tvGpsStatus?.text = "GPS: CONNECTING ($catLabel)..."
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
            tvGpsStatus?.text = "GPS: OFFLINE BUFFER ($catLabel)"
            tvStatusDetail?.text = "$label | Saving locally ($queued queued)"
        } else {
            stopSpin3D()
            moveIconToHeader()
            ivRadarSignal?.visibility = View.VISIBLE
            startRadarPulse()
            statusBanner?.setBackgroundColor(Color.parseColor("#2E7D32"))
            tvGpsStatus?.text = "GPS: CONNECTED & TRACKING ($catLabel)"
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
        stopRecordingAndUpload(discard = true)
        releaseVoicePlayer()
        try {
            networkCallback?.let { connectivityManager?.unregisterNetworkCallback(it) }
        } catch (_: Exception) {
        }
        stopSpin3D()
        stopRadarPulse()
    }
}
