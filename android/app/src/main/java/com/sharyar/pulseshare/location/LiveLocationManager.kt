package com.sharyar.pulseshare.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import com.sharyar.pulseshare.data.remote.SignalingSocketClient
import com.sharyar.pulseshare.domain.model.LiveLocationUpdate
import com.sharyar.pulseshare.network.BluetoothTransportEngine
import com.sharyar.pulseshare.network.LanTransportEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

class LiveLocationManager(
    private val context: Context,
    private val signaling: SignalingSocketClient,
    private val lanEngine: LanTransportEngine,
    private val btEngine: BluetoothTransportEngine
) {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main + kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
            android.util.Log.e("LiveLocationManager", "Location async error: ${t.message}", t)
        }
    )
    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val _sharingWithPeerId = MutableStateFlow<String?>(null)
    val sharingWithPeerId: StateFlow<String?> = _sharingWithPeerId

    private val _sharingExpiresAtMs = MutableStateFlow(0L)
    val sharingExpiresAtMs: StateFlow<Long> = _sharingExpiresAtMs

    private val _peerLocations = MutableStateFlow<Map<String, LiveLocationUpdate>>(emptyMap())
    val peerLocations: StateFlow<Map<String, LiveLocationUpdate>> = _peerLocations

    private val _myLastLocation = MutableStateFlow<Pair<Double, Double>?>(null)
    val myLastLocation: StateFlow<Pair<Double, Double>?> = _myLastLocation

    private var listener: LocationListener? = null
    private var expiryJob: Job? = null
    var activeMessageId: String? = null
        private set
    var onLocalUpdate: ((peerId: String, messageId: String?, active: Boolean, lat: Double?, lon: Double?, acc: Float?) -> Unit)? = null
    var transportDispatcher: (suspend (peerId: String, payload: JSONObject) -> Unit)? = null

    @SuppressLint("MissingPermission")
    fun getBestLastKnownLocation(): Location? {
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        var best: Location? = null
        for (p in providers) {
            runCatching {
                if (locationManager.isProviderEnabled(p) || p == LocationManager.PASSIVE_PROVIDER) {
                    val loc = locationManager.getLastKnownLocation(p)
                    val curBest = best
                    if (loc != null && (curBest == null || loc.time > curBest.time || (curBest.accuracy > loc.accuracy && (System.currentTimeMillis() - loc.time) < 300_000L))) {
                        best = loc
                    }
                }
            }
        }
        if (best != null) {
            _myLastLocation.value = best.latitude to best.longitude
        }
        return best
    }

    @SuppressLint("MissingPermission")
    fun requestSingleFix(onFix: (Location?) -> Unit) {
        val last = getBestLastKnownLocation()
        if (last != null && (System.currentTimeMillis() - last.time) < 60_000L) {
            onFix(last)
            return
        }

        var completed = false
        val singleListener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                if (!completed) {
                    completed = true
                    runCatching { locationManager.removeUpdates(this) }
                    _myLastLocation.value = loc.latitude to loc.longitude
                    onFix(loc)
                }
            }
            override fun onProviderDisabled(provider: String) {}
            override fun onProviderEnabled(provider: String) {}
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        }

        for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            runCatching {
                if (locationManager.isProviderEnabled(p)) {
                    locationManager.requestLocationUpdates(p, 1000L, 0f, singleListener, android.os.Looper.getMainLooper())
                }
            }
        }

        // Timeout fallback after 8 seconds
        scope.launch {
            delay(8000L)
            if (!completed) {
                completed = true
                runCatching { locationManager.removeUpdates(singleListener) }
                onFix(getBestLastKnownLocation())
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startSharing(targetPeerId: String, durationMinutes: Int = 0, chatMessageId: String? = null) {
        stopSharing()
        val expiresAt = if (durationMinutes <= 0) 0L else System.currentTimeMillis() + durationMinutes * 60_000L
        _sharingWithPeerId.value = targetPeerId
        _sharingExpiresAtMs.value = expiresAt
        activeMessageId = chatMessageId

        val locListener = LocationListener { loc ->
            runCatching { publishLocation(targetPeerId, loc, expiresAt, chatMessageId) }
        }
        listener = locListener

        val providers = buildList {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        var bestLast: Location? = getBestLastKnownLocation()
        for (p in providers) {
            runCatching {
                if (locationManager.isProviderEnabled(p) || p == LocationManager.PASSIVE_PROVIDER ||
                    (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S && p == LocationManager.FUSED_PROVIDER)
                ) {
                    locationManager.requestLocationUpdates(p, 2000L, 1f, locListener, android.os.Looper.getMainLooper())
                    val last = locationManager.getLastKnownLocation(p)
                    val curBestLast = bestLast
                    if (last != null && (curBestLast == null || last.time > curBestLast.time)) {
                        bestLast = last
                    }
                }
            }
        }
        val resolvedBest = bestLast
        if (resolvedBest != null) {
            publishLocation(targetPeerId, resolvedBest, expiresAt, chatMessageId)
        } else {
            // Immediately request single fast network fix
            requestSingleFix { freshLoc ->
                if (freshLoc != null && _sharingWithPeerId.value == targetPeerId) {
                    publishLocation(targetPeerId, freshLoc, expiresAt, chatMessageId)
                } else if (_sharingWithPeerId.value == targetPeerId) {
                    publishLiveStartedWithoutFix(targetPeerId, expiresAt, chatMessageId)
                }
            }
        }
        if (bestLast == null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            for (p in providers.filter { it != LocationManager.PASSIVE_PROVIDER }) {
                runCatching {
                    locationManager.getCurrentLocation(p, null, context.mainExecutor) { loc ->
                        if (loc != null && _sharingWithPeerId.value == targetPeerId) {
                            publishLocation(targetPeerId, loc, expiresAt, chatMessageId)
                        }
                    }
                }
            }
        }

        if (expiresAt > 0L) {
            expiryJob = scope.launch {
                val wait = (expiresAt - System.currentTimeMillis()).coerceAtLeast(1000L)
                delay(wait)
                stopSharing()
            }
        }
    }

    fun stopSharing() {
        val target = _sharingWithPeerId.value
        val msgId = activeMessageId
        listener?.let { runCatching { locationManager.removeUpdates(it) } }
        listener = null
        expiryJob?.cancel()
        expiryJob = null
        _sharingWithPeerId.value = null
        _sharingExpiresAtMs.value = 0L
        activeMessageId = null

        if (!target.isNullOrBlank()) {
            onLocalUpdate?.invoke(target, msgId, false, _myLastLocation.value?.first, _myLastLocation.value?.second, null)
            val stopPayload = JSONObject().apply {
                put("type", "location_stop")
                if (!msgId.isNullOrBlank()) put("messageId", msgId)
            }
            scope.launch(Dispatchers.IO) {
                runCatching { transportDispatcher?.invoke(target, stopPayload) }
            }
            signaling.sendSignal("location_stop", targetPeerId = target, payload = stopPayload)
            btEngine.sendFrameToPeer(target, JSONObject().put("type", "location_stop").put("payload", stopPayload))
            lanEngine.discoveredPeers.value[target]?.let { lp ->
                lanEngine.sendFrameToLocalPeer(
                    lp,
                    JSONObject().put("type", "location_stop").put("payload", stopPayload)
                )
            }
        }
    }

    fun onRemoteLocationUpdate(peerId: String, peerName: String, payload: JSONObject) {
        if (!payload.has("latitude") || !payload.has("longitude")) return
        val lat = payload.optDouble("latitude", Double.NaN)
        val lon = payload.optDouble("longitude", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return
        val update = LiveLocationUpdate(
            peerId = peerId,
            peerName = peerName,
            latitude = lat,
            longitude = lon,
            accuracyMeters = payload.optDouble("accuracyMeters", 10.0).toFloat(),
            expiresAtMs = payload.optLong("expiresAtMs", System.currentTimeMillis() + 900_000L),
            updatedAtMs = System.currentTimeMillis(),
            active = true
        )
        _peerLocations.value = _peerLocations.value + (peerId to update)
    }

    private fun publishLiveStartedWithoutFix(
        targetPeerId: String,
        expiresAtMs: Long,
        chatMessageId: String?
    ) {
        val payload = JSONObject()
            .put("type", "location_update")
            .put("expiresAtMs", expiresAtMs)
            .put("active", true)
        if (!chatMessageId.isNullOrBlank()) {
            payload.put("messageId", chatMessageId)
        }
        scope.launch(Dispatchers.IO) {
            runCatching { transportDispatcher?.invoke(targetPeerId, payload) }
        }
        signaling.sendSignal("location_update", targetPeerId = targetPeerId, payload = payload)
        btEngine.sendFrameToPeer(targetPeerId, JSONObject().put("type", "location_update").put("payload", payload))
        lanEngine.discoveredPeers.value[targetPeerId]?.let { lp ->
            lanEngine.sendFrameToLocalPeer(
                lp,
                JSONObject().put("type", "location_update").put("payload", payload)
            )
        }
    }

    fun onRemoteLocationStopped(peerId: String) {
        val cur = _peerLocations.value[peerId] ?: return
        _peerLocations.value = _peerLocations.value + (peerId to cur.copy(active = false))
    }

    private fun publishLocation(
        targetPeerId: String,
        loc: Location,
        expiresAtMs: Long,
        chatMessageId: String? = null
    ) {
        _myLastLocation.value = loc.latitude to loc.longitude
        onLocalUpdate?.invoke(targetPeerId, chatMessageId, true, loc.latitude, loc.longitude, loc.accuracy)
        val payload = JSONObject()
            .put("type", "location_update")
            .put("latitude", loc.latitude)
            .put("longitude", loc.longitude)
            .put("accuracyMeters", loc.accuracy.toDouble())
            .put("expiresAtMs", expiresAtMs)
        if (!chatMessageId.isNullOrBlank()) {
            payload.put("messageId", chatMessageId)
        }

        scope.launch(Dispatchers.IO) {
            runCatching { transportDispatcher?.invoke(targetPeerId, payload) }
        }
        signaling.sendSignal("location_update", targetPeerId = targetPeerId, payload = payload)
        btEngine.sendFrameToPeer(targetPeerId, JSONObject().put("type", "location_update").put("payload", payload))
        lanEngine.discoveredPeers.value[targetPeerId]?.let { lp ->
            lanEngine.sendFrameToLocalPeer(
                lp,
                JSONObject().put("type", "location_update").put("payload", payload)
            )
        }
    }
}
