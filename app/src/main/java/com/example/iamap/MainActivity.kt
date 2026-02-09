package com.example.iamap

import android.graphics.PointF
import android.os.Bundle
import android.view.MotionEvent
import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.iamap.offline.ApiConfig
import com.example.iamap.offline.BBox
import com.example.iamap.offline.LocalTileServer
import com.example.iamap.offline.PackFiles
import com.example.iamap.offline.PackManager
import com.example.iamap.offline.PackRegistry
import com.example.iamap.offline.PackScheduler
import com.example.iamap.ui.theme.OsAppTheme
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.annotations.Marker
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.Priority

class MainActivity : ComponentActivity() {
    private lateinit var tileServer: LocalTileServer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val packManager = PackManager(applicationContext)
        tileServer = LocalTileServer(9090, packManager)
        tileServer.startServer()

        MapLibre.getInstance(this)

        setContent {
            OsAppTheme {
                MapScreen(tileServer.port(), packManager)
            }
        }
    }

    override fun onDestroy() {
        tileServer.stop()
        super.onDestroy()
    }
}

@Composable
private fun MapScreen(tilePort: Int, packManager: PackManager) {
    val mapView = rememberMapViewWithLifecycle()
    val context = LocalContext.current
    val defaultPackId = "default"
    val defaultPackFile = PackFiles.packFile(context, defaultPackId)
    val basePackId = "uk_base"
    val basePackFile = PackFiles.packFile(context, basePackId)

    var showMenu by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }

    var selecting by remember { mutableStateOf(false) }
    var firstCorner by remember { mutableStateOf<LatLng?>(null) }
    var secondCorner by remember { mutableStateOf<LatLng?>(null) }
    var showConfirm by remember { mutableStateOf(false) }
    var selectionConfirmed by remember { mutableStateOf(false) }
    var selectionStatus by remember { mutableStateOf("No selection") }

    var regionName by remember { mutableStateOf("My region") }
    var maxOsZoom by remember { mutableStateOf(4f) }
    var packList by remember { mutableStateOf(PackRegistry.list(context)) }
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var lastCamera by remember { mutableStateOf<CameraPosition?>(null) }
    var mapInitialized by remember { mutableStateOf(false) }
    var downloadStatus by remember { mutableStateOf("Idle") }
    var userLatLng by remember { mutableStateOf<LatLng?>(null) }
    var userBearing by remember { mutableStateOf(0f) }
    var hasLocationPermission by remember { mutableStateOf(false) }
    var calibrating by remember { mutableStateOf(false) }
    var calibStatus by remember { mutableStateOf("Not calibrated") }

    val prefs = remember {
        context.getSharedPreferences("iamap_prefs", Context.MODE_PRIVATE)
    }
    var calibLatOffset by remember { mutableStateOf(prefs.getFloat("calib_lat_offset", 0f).toDouble()) }
    var calibLonOffset by remember { mutableStateOf(prefs.getFloat("calib_lon_offset", 0f).toDouble()) }

    val locationClient = remember { LocationServices.getFusedLocationProviderClient(context) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasLocationPermission = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    }

    val workInfos by WorkManager.getInstance(context)
        .getWorkInfosByTagLiveData(PackScheduler.TAG_DOWNLOAD)
        .observeAsState()

    val activeWork = workInfos?.maxByOrNull { it.runAttemptCount }
    val workByPackId = workInfos?.associateBy { info ->
        info.tags.firstOrNull { it.startsWith("pack:") }?.removePrefix("pack:")
    } ?: emptyMap()
    val activeDownloads = workInfos?.filter { info ->
        info.tags.any { it.startsWith("pack:") } &&
            (info.state == WorkInfo.State.RUNNING || info.state == WorkInfo.State.ENQUEUED)
    } ?: emptyList()
    val errorText = activeWork?.outputData?.getString(com.example.iamap.offline.DownloadPackWorker.KEY_ERROR)
    val progressState = activeWork?.progress?.getString(com.example.iamap.offline.DownloadPackWorker.KEY_PROGRESS_STATE)
    val progressDone = activeWork?.progress?.getLong(com.example.iamap.offline.DownloadPackWorker.KEY_PROGRESS_DONE, 0L) ?: 0L
    val progressTotal = activeWork?.progress?.getLong(com.example.iamap.offline.DownloadPackWorker.KEY_PROGRESS_TOTAL, 0L) ?: 0L

    val statusText = when (activeWork?.state) {
        WorkInfo.State.ENQUEUED -> "Download queued"
        WorkInfo.State.RUNNING -> {
            val pct = if (progressTotal > 0L) ((progressDone * 100) / progressTotal) else 0
            val base = progressState ?: "Working"
            "$base: $progressDone/$progressTotal ($pct%)"
        }
        WorkInfo.State.SUCCEEDED -> "Download complete"
        WorkInfo.State.FAILED -> "Download failed${if (errorText.isNullOrBlank()) "" else ": $errorText"}"
        WorkInfo.State.CANCELLED -> "Download cancelled"
        else -> "Idle"
    }

    LaunchedEffect(Unit) {
        val existing = PackRegistry.list(context)
        if (existing.isEmpty() && !basePackFile.exists()) {
            val ukBbox = BBox(-8.65, 49.9, 1.77, 60.9)
            PackScheduler.enqueueDownload(
                context,
                basePackId,
                "UK Base (os z0)",
                ukBbox,
                minZ = 0,
                maxZ = 0,
                apiKey = ApiConfig.osApiKey(context)
            )
        }
    }

    LaunchedEffect(activeWork?.state) {
        if (activeWork?.state == WorkInfo.State.SUCCEEDED) {
            packList = PackRegistry.list(context)
            val latest = packList.firstOrNull()
            if (latest != null) {
                packManager.setActivePackId(latest.id)
                applyStylePreserveCamera(mapRef, mapStyleJson(tilePort), lastCamera)
            } else if (defaultPackFile.exists()) {
                packManager.setActivePack(defaultPackFile)
                applyStylePreserveCamera(mapRef, mapStyleJson(tilePort), lastCamera)
            } else if (basePackFile.exists()) {
                packManager.setActivePack(basePackFile)
                applyStylePreserveCamera(mapRef, mapStyleJson(tilePort), lastCamera)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }) { view ->
            view.getMapAsync { map ->
                if (!mapInitialized) {
                    mapInitialized = true
                    mapRef = map
                    map.addOnCameraIdleListener {
                        lastCamera = map.cameraPosition
                    }
                    applyStylePreserveCamera(mapRef, mapStyleJson(tilePort), lastCamera)
                    if (lastCamera == null) {
                        map.cameraPosition = CameraPosition.Builder()
                            .target(LatLng(51.505, -0.12))
                            .zoom(7.5)
                            .build()
                    }
                    map.getStyle { style ->
                        ensureUserLayer(style, context)
                    }
                }
            }
            view.setOnTouchListener { _, event ->
                val map = mapRef ?: return@setOnTouchListener false
                if (calibrating) {
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        val screenPoint = PointF(event.x, event.y)
                        val tapped = map.projection.fromScreenLocation(screenPoint)
                        val gps = userLatLng
                        if (gps != null) {
                            val dLat = tapped.latitude - gps.latitude
                            val dLon = tapped.longitude - gps.longitude
                            calibLatOffset = dLat
                            calibLonOffset = dLon
                            prefs.edit()
                                .putFloat("calib_lat_offset", dLat.toFloat())
                                .putFloat("calib_lon_offset", dLon.toFloat())
                                .apply()
                            calibStatus = "Calibrated"
                        } else {
                            calibStatus = "No GPS fix"
                        }
                        calibrating = false
                        showMenu = true
                    }
                    return@setOnTouchListener true
                }
                if (!selecting) return@setOnTouchListener false

                val screenPoint = PointF(event.x, event.y)
                val latLng = map.projection.fromScreenLocation(screenPoint)
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        firstCorner = latLng
                        secondCorner = latLng
                        selectionConfirmed = false
                        selectionStatus = "Selecting..."
                        updateSelectionOverlay(map, firstCorner, secondCorner)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        secondCorner = latLng
                        updateSelectionOverlay(map, firstCorner, secondCorner)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        secondCorner = latLng
                        updateSelectionOverlay(map, firstCorner, secondCorner)
                        selecting = false
                        showConfirm = true
                        selectionStatus = "Selection complete"
                        true
                    }
                    else -> false
                }
            }
        }

        LaunchedEffect(Unit) {
            val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
            val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
            hasLocationPermission = fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
            if (!hasLocationPermission) {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        }

        DisposableEffect(hasLocationPermission) {
            if (!hasLocationPermission) {
                return@DisposableEffect onDispose { }
            }

            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000).build()
            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    val loc = result.lastLocation ?: return
                    userLatLng = LatLng(loc.latitude, loc.longitude)
                    val adjusted = LatLng(
                        loc.latitude + calibLatOffset,
                        loc.longitude + calibLonOffset
                    )
                    updateUserLocationSource(mapRef, adjusted, userBearing, context)
                }
            }
            locationClient.requestLocationUpdates(request, callback, context.mainLooper)

            onDispose {
                locationClient.removeLocationUpdates(callback)
            }
        }

        DisposableEffect(Unit) {
            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            if (sensor == null) {
                return@DisposableEffect onDispose { }
            }
            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val rotationMatrix = FloatArray(9)
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    val orientation = FloatArray(3)
                    SensorManager.getOrientation(rotationMatrix, orientation)
                    val azimuth = Math.toDegrees(orientation[0].toDouble()).toFloat()
                    userBearing = (azimuth + 360f) % 360f
                    val gps = userLatLng
                    if (gps != null) {
                        val adjusted = LatLng(
                            gps.latitude + calibLatOffset,
                            gps.longitude + calibLonOffset
                        )
                        updateUserLocationSource(mapRef, adjusted, userBearing, context)
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                    Unit
                }
            }
            sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            onDispose { sensorManager.unregisterListener(listener) }
        }

        Column(
            modifier = Modifier
                .padding(12.dp)
                .background(Color(0xCC101413))
                .padding(12.dp)
        ) {
            Button(onClick = { showMenu = !showMenu }) { Text("Menu") }
            Spacer(modifier = Modifier.height(8.dp))
            SelectionContainer { Text(text = statusText, color = Color.White) }
        }

        if (showMenu) {
            Column(
                modifier = Modifier
                    .padding(12.dp)
                    .background(Color(0xEE111111))
                    .padding(12.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        showAddDialog = true
                        showMenu = false
                    }) { Text("Add new region") }
                    Button(onClick = {
                        calibrating = true
                        showMenu = false
                        calibStatus = "Tap your true position on the map"
                    }) { Text("Calibrate location") }
                    Button(onClick = { showMenu = false }) { Text("Close") }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = "Calibration: $calibStatus", color = Color.White)
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = "Downloaded regions", color = Color.White)
                Spacer(modifier = Modifier.height(8.dp))
                packList.forEach { pack ->
                    val work = workByPackId[pack.id]
                    val isActive = work != null &&
                        (work.state == WorkInfo.State.RUNNING || work.state == WorkInfo.State.ENQUEUED)
                    val packDone = work?.progress?.getLong(
                        com.example.iamap.offline.DownloadPackWorker.KEY_PROGRESS_DONE,
                        0L
                    ) ?: 0L
                    val packTotal = work?.progress?.getLong(
                        com.example.iamap.offline.DownloadPackWorker.KEY_PROGRESS_TOTAL,
                        0L
                    ) ?: 0L
                    val progress = if (packTotal > 0L) packDone.toFloat() / packTotal.toFloat() else 0f

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            packManager.setActivePackId(pack.id)
                            applyStylePreserveCamera(mapRef, mapStyleJson(tilePort), lastCamera)
                        }) { Text(pack.name) }
                        Text(text = formatSize(PackFiles.packFile(context, pack.id).length()), color = Color.White)
                        if (isActive) {
                            Button(onClick = { WorkManager.getInstance(context).cancelAllWorkByTag(PackScheduler.packTag(pack.id)) }) {
                                Text("Cancel")
                            }
                        } else {
                            Button(onClick = { deleteTarget = pack.id }) { Text("Delete") }
                        }
                    }
                    if (isActive) {
                        Spacer(modifier = Modifier.height(4.dp))
                        if (packTotal > 0L) {
                            LinearProgressIndicator(progress = progress)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Downloading: $packDone/$packTotal",
                                color = Color.White
                            )
                        } else {
                            LinearProgressIndicator()
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(text = "Downloading: preparing...", color = Color.White)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                }

                if (activeDownloads.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = "Active downloads", color = Color.White)
                    Spacer(modifier = Modifier.height(8.dp))
                    activeDownloads.forEach { info ->
                        val packId = info.tags.firstOrNull { it.startsWith("pack:") }?.removePrefix("pack:") ?: "unknown"
                        val done = info.progress.getLong(
                            com.example.iamap.offline.DownloadPackWorker.KEY_PROGRESS_DONE,
                            0L
                        )
                        val total = info.progress.getLong(
                            com.example.iamap.offline.DownloadPackWorker.KEY_PROGRESS_TOTAL,
                            0L
                        )
                        val progress = if (total > 0L) done.toFloat() / total.toFloat() else 0f
                        Text(text = "Pack: $packId", color = Color.White)
                        if (total > 0L) {
                            LinearProgressIndicator(progress = progress)
                        } else {
                            LinearProgressIndicator()
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Button(onClick = { WorkManager.getInstance(context).cancelWorkById(info.id) }) {
                            Text("Cancel $packId")
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
        }

        if (showAddDialog) {
            AlertDialog(
                onDismissRequest = {
                    showAddDialog = false
                    showMenu = true
                },
                title = { Text("Add new region") },
                text = {
                    Column {
                        OutlinedTextField(
                            value = regionName,
                            onValueChange = { regionName = it },
                            label = { Text("Name") }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = "Max OS zoom: ${maxOsZoom.toInt()}")
                        Slider(
                            value = maxOsZoom,
                            onValueChange = { maxOsZoom = it },
                            valueRange = 0f..9f,
                            steps = 8
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = "Selection: $selectionStatus")
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = "Download: $downloadStatus")
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                selecting = true
                                showAddDialog = false
                                showMenu = false
                                firstCorner = null
                                secondCorner = null
                                selectionConfirmed = false
                                selectionStatus = "Tap and drag on map"
                                mapRef?.let { updateSelectionOverlay(it, firstCorner, secondCorner) }
                            }) { Text("Select rectangle") }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (!selectionConfirmed || firstCorner == null || secondCorner == null) {
                            selectionStatus = "Confirm selection first"
                            return@TextButton
                        }
                        val minLon = minOf(firstCorner!!.longitude, secondCorner!!.longitude)
                        val maxLon = maxOf(firstCorner!!.longitude, secondCorner!!.longitude)
                        val minLat = minOf(firstCorner!!.latitude, secondCorner!!.latitude)
                        val maxLat = maxOf(firstCorner!!.latitude, secondCorner!!.latitude)
                        val bbox = BBox(minLon, minLat, maxLon, maxLat)
                        val baseId = regionName.lowercase().replace("[^a-z0-9_-]".toRegex(), "_")
                        val id = if (PackFiles.packFile(context, baseId).exists()) {
                            "${baseId}_${System.currentTimeMillis()}"
                        } else {
                            baseId
                        }
                        PackScheduler.enqueueDownload(
                            context,
                            id,
                            regionName,
                            bbox,
                            minZ = 0,
                            maxZ = maxOsZoom.toInt(),
                            apiKey = ApiConfig.osApiKey(context)
                        )
                        downloadStatus = "Queued ($id)"
                        showAddDialog = false
                        showMenu = true
                        packList = PackRegistry.list(context)
                    }) { Text("Download") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showAddDialog = false
                        showMenu = true
                    }) { Text("Cancel") }
                }
            )
        }

        if (deleteTarget != null) {
            AlertDialog(
                onDismissRequest = { deleteTarget = null },
                title = { Text("Delete region?") },
                text = { Text("This will remove the downloaded pack.") },
                confirmButton = {
                    TextButton(onClick = {
                        PackRegistry.delete(context, deleteTarget!!)
                        packList = PackRegistry.list(context)
                        deleteTarget = null
                    }) { Text("Delete") }
                },
                dismissButton = {
                    TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
                }
            )
        }

        if (showConfirm && firstCorner != null && secondCorner != null) {
            AlertDialog(
                onDismissRequest = {
                    showConfirm = false
                    showAddDialog = true
                },
                title = { Text("Use this rectangle?") },
                text = {
                    Text(
                        "First: ${firstCorner!!.latitude}, ${firstCorner!!.longitude}\n" +
                            "Second: ${secondCorner!!.latitude}, ${secondCorner!!.longitude}"
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showConfirm = false
                        showAddDialog = true
                        selectionConfirmed = true
                        selectionStatus = "Confirmed"
                    }) { Text("Looks good") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showConfirm = false
                        firstCorner = null
                        secondCorner = null
                        mapRef?.let { updateSelectionOverlay(it, firstCorner, secondCorner) }
                        showAddDialog = true
                        selectionConfirmed = false
                        selectionStatus = "Reset"
                    }) { Text("Reset") }
                }
            )
        }
    }
}

@Composable
private fun rememberMapViewWithLifecycle(): MapView {
    val context = LocalContext.current
    val mapView = remember { MapView(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    return mapView
}

private fun mapStyleJson(tilePort: Int): String {
    return """
        {
          "version": 8,
          "sources": {
            "os": {
              "type": "raster",
              "tiles": ["http://127.0.0.1:${tilePort}/os/{z}/{x}/{y}.png"],
              "minzoom": 0,
              "maxzoom": 22,
              "tileSize": 256
            }
          },
          "layers": [
            {"id": "bg", "type": "background", "paint": {"background-color": "#101413"}},
            {"id": "os", "type": "raster", "source": "os"}
          ]
        }
    """.trimIndent()
}

private fun applyStylePreserveCamera(
    map: MapLibreMap?,
    styleJson: String,
    lastCamera: CameraPosition?
) {
    if (map == null) return
    map.setStyle(Style.Builder().fromJson(styleJson)) {
        if (lastCamera != null) {
            map.cameraPosition = lastCamera
        }
    }
}

private fun ensureUserLayer(style: Style, context: Context) {
    val sourceId = "user-location-source"
    val layerId = "user-location-layer"
    if (style.getSource(sourceId) == null) {
        style.addSource(GeoJsonSource(sourceId))
    }
    if (style.getLayer(layerId) == null) {
        if (style.getImage("user-arrow") == null) {
            style.addImage("user-arrow", createArrowBitmap(context))
        }
        val layer = SymbolLayer(layerId, sourceId).withProperties(
            PropertyFactory.iconImage("user-arrow"),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconRotate(0f),
            PropertyFactory.iconRotationAlignment("map"),
            PropertyFactory.iconAnchor("center"),
            PropertyFactory.iconSize(1.4f)
        )
        style.addLayer(layer)
    }
}

private fun updateUserLocationSource(
    map: MapLibreMap?,
    latLng: LatLng?,
    bearing: Float,
    context: Context
) {
    if (map == null || latLng == null) return
    map.getStyle { style ->
        ensureUserLayer(style, context)
        val source = style.getSourceAs<GeoJsonSource>("user-location-source") ?: return@getStyle
        val geoJson = """
            {
              "type": "Feature",
              "geometry": {
                "type": "Point",
                "coordinates": [${latLng.longitude}, ${latLng.latitude}]
              },
              "properties": {
                "bearing": ${bearing.toDouble()}
              }
            }
        """.trimIndent()
        source.setGeoJson(geoJson)
        val layer = style.getLayerAs<SymbolLayer>("user-location-layer")
        layer?.setProperties(PropertyFactory.iconRotate(bearing))
    }
}

private fun createArrowBitmap(context: Context): Bitmap {
    val size = (24 * context.resources.displayMetrics.density).toInt().coerceAtLeast(24)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = 0xFF00BCD4.toInt()
    paint.style = Paint.Style.FILL

    val path = Path()
    val cx = size / 2f
    val top = size * 0.1f
    val left = size * 0.25f
    val right = size * 0.75f
    val bottom = size * 0.9f
    path.moveTo(cx, top)
    path.lineTo(right, bottom)
    path.lineTo(cx, bottom * 0.7f)
    path.lineTo(left, bottom)
    path.close()
    canvas.drawPath(path, paint)
    return bitmap
}

private fun updateSelectionOverlay(
    map: MapLibreMap,
    first: LatLng?,
    second: LatLng?
) {
    map.getStyle { style ->
        val sourceId = "selection-source"
        val lineId = "selection-line"

        val source = style.getSourceAs<GeoJsonSource>(sourceId)
            ?: GeoJsonSource(sourceId).also { style.addSource(it) }

        if (first == null || second == null) {
            source.setGeoJson("{\"type\":\"FeatureCollection\",\"features\":[]}")
            if (style.getLayer(lineId) == null) {
                style.addLayer(LineLayer(lineId, sourceId).withProperties())
            }
            return@getStyle
        }

        val minLon = minOf(first.longitude, second.longitude)
        val maxLon = maxOf(first.longitude, second.longitude)
        val minLat = minOf(first.latitude, second.latitude)
        val maxLat = maxOf(first.latitude, second.latitude)

        val geoJson = """
            {
              "type": "FeatureCollection",
              "features": [
                {
                  "type": "Feature",
                  "geometry": {
                    "type": "Polygon",
                    "coordinates": [[
                      [$minLon, $minLat],
                      [$maxLon, $minLat],
                      [$maxLon, $maxLat],
                      [$minLon, $maxLat],
                      [$minLon, $minLat]
                    ]]
                  }
                }
              ]
            }
        """.trimIndent()
        source.setGeoJson(geoJson)

        if (style.getLayer(lineId) == null) {
            val line = LineLayer(lineId, sourceId).withProperties(
                PropertyFactory.lineColor("#66aaff"),
                PropertyFactory.lineWidth(2f),
                PropertyFactory.lineDasharray(arrayOf(2f, 2f))
            )
            style.addLayer(line)
        }
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format("%.2f GB", gb)
}
