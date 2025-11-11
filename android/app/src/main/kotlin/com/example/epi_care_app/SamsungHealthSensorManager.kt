package com.example.epi_care_app

import android.app.Activity
import android.content.Context
import android.util.Log
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel

import com.samsung.android.service.health.tracking.ConnectionListener
import com.samsung.android.service.health.tracking.HealthTracker
import com.samsung.android.service.health.tracking.HealthTrackerException
import com.samsung.android.service.health.tracking.HealthTrackingService
import com.samsung.android.service.health.tracking.data.DataPoint
import com.samsung.android.service.health.tracking.data.HealthTrackerType
import com.samsung.android.service.health.tracking.data.ValueKey

class SamsungHealthSensorManager(
    private val context: Context,
    private val activity: Activity
) {
    companion object {
        private const val TAG = "HealthSensorManager"
        const val METHOD_CHANNEL = "com.example.epi_care_app/health_sensor"
        const val EVENT_CHANNEL = "com.example.epi_care_app/health_sensor_stream"
    }

    private var healthTrackingService: HealthTrackingService? = null
    private val activeTrackers = mutableMapOf<String, HealthTracker>()
    private var isTracking = false
    private var eventSink: EventChannel.EventSink? = null

    fun setupMethodChannel(methodChannel: MethodChannel) {
        methodChannel.setMethodCallHandler { call, result ->
            when (call.method) {
                "initialize" -> initialize(result)
                "startTracking" -> {
                    val trackers = call.argument<List<String>>("trackers")
                    startTracking(result, trackers)
                }
                "stopTracking" -> stopTracking(result)
                "isConnected" -> result.success(healthTrackingService != null)
                else -> result.notImplemented()
            }
        }
    }

    fun setupEventChannel(eventChannel: EventChannel) {
        eventChannel.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                eventSink = events
                Log.d(TAG, "Event channel listener attached")
            }
            override fun onCancel(arguments: Any?) {
                eventSink = null
                Log.d(TAG, "Event channel listener cancelled")
            }
        })
    }

    private fun initialize(result: MethodChannel.Result) {
        try {
            val connectionListener = object : ConnectionListener {
                override fun onConnectionSuccess() {
                    Log.d(TAG, "Health Tracking Service connected successfully")
                    result.success(mapOf("success" to true, "message" to "Samsung Health Sensor 연결 성공"))
                }
                override fun onConnectionEnded() {
                    Log.d(TAG, "Health Tracking Service connection ended")
                    healthTrackingService = null
                }
                override fun onConnectionFailed(error: HealthTrackerException?) {
                    val errorMsg = "Samsung Health Sensor 연결 실패: ${error?.message}"
                    Log.e(TAG, errorMsg, error)
                    result.error("CONNECTION_FAILED", errorMsg, error?.message)
                }
            }
            healthTrackingService = HealthTrackingService(connectionListener, context)
            healthTrackingService?.connectService()
        } catch (e: Exception) {
            val errorMsg = "초기화 실패: ${e.message}"
            Log.e(TAG, errorMsg, e)
            result.error("INITIALIZATION_ERROR", errorMsg, e.message)
        }
    }

    private fun startTracking(result: MethodChannel.Result, requestedTrackers: List<String>?) {
        if (healthTrackingService == null) {
            result.error("NOT_INITIALIZED", "먼저 initialize()를 호출해주세요", null)
            return
        }

        // mf_bia는 잠시 제외 (SDK 버전별 키 상이)
        val trackers = (requestedTrackers ?: listOf("heart_rate", "spo2"))
            .filter { it.lowercase() != "mf_bia" }

        val successfulTrackers = mutableListOf<String>()
        val failedTrackers = mutableListOf<String>()

        try {
            for (trackerName in trackers) {
                val trackerType = mapTrackerNameToType(trackerName)
                if (trackerType == null) {
                    Log.w(TAG, "Unknown tracker type: $trackerName")
                    failedTrackers.add(trackerName)
                    continue
                }

                try {
                    val tracker = healthTrackingService!!.getHealthTracker(trackerType)
                    if (tracker == null) {
                        failedTrackers.add(trackerName)
                        continue
                    }
                    tracker.setEventListener(createTrackerListener(trackerName))
                    activeTrackers[trackerName] = tracker
                    successfulTrackers.add(trackerName)
                    Log.d(TAG, "Started tracking: $trackerName")
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to start tracker $trackerName: ${e.message}")
                    failedTrackers.add(trackerName)
                }
            }

            isTracking = successfulTrackers.isNotEmpty()

            result.success(
                mapOf(
                    "success" to isTracking,
                    "message" to if (isTracking) "센서 추적 시작됨" else "시작된 트래커가 없습니다",
                    "activeTrackers" to successfulTrackers,
                    "failedTrackers" to failedTrackers
                )
            )
        } catch (e: Exception) {
            val errorMsg = "센서 추적 시작 실패: ${e.message}"
            Log.e(TAG, errorMsg, e)
            result.error("START_TRACKING_ERROR", errorMsg, e.message)
        }
    }

    private fun stopTracking(result: MethodChannel.Result) {
        try {
            for ((name, tracker) in activeTrackers) {
                try {
                    tracker.unsetEventListener()
                    Log.d(TAG, "Stopped tracking: $name")
                } catch (e: Exception) {
                    Log.w(TAG, "Error stopping tracker $name: ${e.message}")
                }
            }
            activeTrackers.clear()
            isTracking = false
            Log.d(TAG, "All sensor tracking stopped")
            result.success(mapOf("success" to true, "message" to "센서 추적 중지됨"))
        } catch (e: Exception) {
            val errorMsg = "센서 추적 중지 실패: ${e.message}"
            Log.e(TAG, errorMsg, e)
            result.error("STOP_TRACKING_ERROR", errorMsg, e.message)
        }
    }

    private fun mapTrackerNameToType(name: String): HealthTrackerType? = when (name.lowercase()) {
        "heart_rate"       -> HealthTrackerType.HEART_RATE_CONTINUOUS
        "spo2"             -> HealthTrackerType.SPO2_ON_DEMAND
        "skin_temperature" -> HealthTrackerType.SKIN_TEMPERATURE_ON_DEMAND
        "ppg"              -> HealthTrackerType.PPG_CONTINUOUS
        "ecg"              -> HealthTrackerType.ECG_ON_DEMAND
        "bia"              -> HealthTrackerType.BIA_ON_DEMAND
        // "mf_bia"         -> HealthTrackerType.MF_BIA_ON_DEMAND  // ← 버전별 키 상이로 일시 제외
        "eda"              -> HealthTrackerType.EDA_CONTINUOUS
        else               -> null
    }

    private fun createTrackerListener(trackerName: String): HealthTracker.TrackerEventListener {
        return object : HealthTracker.TrackerEventListener {
            override fun onDataReceived(dataPoints: MutableList<DataPoint>) {
                for (dataPoint in dataPoints) {
                    try {
                        val data = extractDataFromPoint(trackerName, dataPoint)
                        if (data != null) {
                            Log.d(TAG, "$trackerName data: $data")
                            eventSink?.success(data)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error extracting data from $trackerName: ${e.message}", e)
                    }
                }
            }
            override fun onError(trackerError: HealthTracker.TrackerError?) {
                val errorMsg = "$trackerName Error: ${trackerError?.name}"
                Log.e(TAG, errorMsg)
                eventSink?.error("${trackerName.uppercase()}_ERROR", errorMsg, trackerError?.name)
            }
            override fun onFlushCompleted() {
                Log.d(TAG, "$trackerName flush completed")
            }
        }
    }

    private fun extractDataFromPoint(trackerName: String, dataPoint: DataPoint): Map<String, Any>? {
        val timestamp = System.currentTimeMillis()
        val base = mutableMapOf<String, Any>(
            "type" to trackerName,
            "timestamp" to timestamp
        )

        return try {
            when (trackerName.lowercase()) {
                "heart_rate" -> {
                    val hr: Int? = dataPoint.getValue(ValueKey.HeartRateSet.HEART_RATE)
                    val status: Int? = dataPoint.getValue(ValueKey.HeartRateSet.HEART_RATE_STATUS)
                    val ibiList: List<Int>? = dataPoint.getValue(ValueKey.HeartRateSet.IBI_LIST)
                    if (hr != null) base["value"] = hr
                    if (status != null) base["status"] = status
                    if (ibiList != null) base["ibiList"] = ibiList
                    base
                }
                "spo2" -> {
                    val spo2: Int? = dataPoint.getValue(ValueKey.SpO2Set.SPO2)
                    val status: Int? = dataPoint.getValue(ValueKey.SpO2Set.STATUS)
                    val hr: Int? = dataPoint.getValue(ValueKey.SpO2Set.HEART_RATE)
                    if (spo2 != null) base["value"] = spo2
                    if (status != null) base["status"] = status
                    if (hr != null) base["heartRate"] = hr
                    base
                }
                "skin_temperature" -> {
                    val obj: Float? = dataPoint.getValue(ValueKey.SkinTemperatureSet.OBJECT_TEMPERATURE)
                    val amb: Float? = dataPoint.getValue(ValueKey.SkinTemperatureSet.AMBIENT_TEMPERATURE)
                    val status: Int? = dataPoint.getValue(ValueKey.SkinTemperatureSet.STATUS)
                    if (obj != null) base["object"] = obj
                    if (amb != null) base["ambient"] = amb
                    if (status != null) base["status"] = status
                    base["unit"] = "°C"
                    base
                }
                "ppg" -> {
                    // 네 SDK 기준: 스칼라 Int 값들
                    val ppgGreen: Int? = dataPoint.getValue(ValueKey.PpgSet.PPG_GREEN)
                    val ppgRed: Int? = dataPoint.getValue(ValueKey.PpgSet.PPG_RED)
                    val ppgIr: Int? = dataPoint.getValue(ValueKey.PpgSet.PPG_IR)

                    val metrics = mutableMapOf<String, Any>()
                    if (ppgGreen != null) metrics["ppg_green"] = ppgGreen
                    if (ppgRed != null)   metrics["ppg_red"]   = ppgRed
                    if (ppgIr != null)    metrics["ppg_ir"]    = ppgIr

                    if (metrics.isNotEmpty()) {
                        base["metrics"] = metrics
                        // 첫 가용값을 대표값으로
                        base["value"] = (ppgGreen ?: ppgRed ?: ppgIr ?: 0)
                        base
                    } else null
                }

                "ecg" -> {
                    // 네 SDK 기준: 스칼라 Float / Int 상태코드
                    val ecgMv: Float? = dataPoint.getValue(ValueKey.EcgSet.ECG_MV)
                    val leadOff: Int? = dataPoint.getValue(ValueKey.EcgSet.LEAD_OFF)
                    val seq: Int? = dataPoint.getValue(ValueKey.EcgSet.SEQUENCE)

                    val metrics = mutableMapOf<String, Any>()
                    if (ecgMv != null)  metrics["mv"] = ecgMv
                    if (leadOff != null) metrics["lead_off"] = leadOff   // 0/1 등 상태코드
                    if (seq != null)     metrics["seq"] = seq

                    if (metrics.isNotEmpty()) {
                        base["metrics"] = metrics
                        // 대표값
                        if (ecgMv != null) base["value"] = ecgMv
                        base
                    } else null
                }
                "eda" -> {
                    val sc: Float? = dataPoint.getValue(ValueKey.EdaSet.SKIN_CONDUCTANCE)
                    val status: Int? = dataPoint.getValue(ValueKey.EdaSet.STATUS)
                    if (sc != null) base["value"] = sc
                    if (status != null) base["status"] = status
                    base["unit"] = "μS"
                    base
                }
                "bia" -> {
                    val bodyWater: Float? = dataPoint.getValue(ValueKey.BiaSet.TOTAL_BODY_WATER)
                    val fatRatio: Float? = dataPoint.getValue(ValueKey.BiaSet.BODY_FAT_RATIO)
                    val skeletal: Float? = dataPoint.getValue(ValueKey.BiaSet.SKELETAL_MUSCLE_MASS)
                    val impMag: Float? = dataPoint.getValue(ValueKey.BiaSet.BODY_IMPEDANCE_MAGNITUDE)
                    val impDeg: Float? = dataPoint.getValue(ValueKey.BiaSet.BODY_IMPEDANCE_DEGREE)
                    val status: Int? = dataPoint.getValue(ValueKey.BiaSet.STATUS)
                    val metrics = mutableMapOf<String, Any>()
                    if (bodyWater != null) metrics["total_body_water"] = bodyWater
                    if (fatRatio != null) metrics["body_fat_ratio"] = fatRatio
                    if (skeletal != null) metrics["skeletal_muscle_mass"] = skeletal
                    if (impMag != null) metrics["impedance_magnitude"] = impMag
                    if (impDeg != null) metrics["impedance_degree"] = impDeg
                    if (status != null) base["status"] = status
                    if (metrics.isNotEmpty()) {
                        base["metrics"] = metrics
                        if (impMag != null) base["value"] = impMag
                        base
                    } else null
                }
                else -> {
                    Log.w(TAG, "Unknown sensor type for data extraction: $trackerName")
                    base["value"] = 0
                    base["metrics"] = mapOf("raw" to "unknown")
                    base
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to extract data for $trackerName: ${e.message}", e)
            null
        }
    }

    fun dispose() {
        try {
            stopTracking(object : MethodChannel.Result {
                override fun success(result: Any?) {}
                override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) {}
                override fun notImplemented() {}
            })
            healthTrackingService?.disconnectService()
            healthTrackingService = null
            eventSink = null
            Log.d(TAG, "Resources disposed")
        } catch (e: Exception) {
            Log.e(TAG, "Error disposing resources: ${e.message}", e)
        }
    }
}