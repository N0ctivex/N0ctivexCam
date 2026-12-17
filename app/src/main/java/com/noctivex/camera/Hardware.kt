package com.noctivex.camera

import android.hardware.camera2.*
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.media.MediaCodecList
import android.media.MediaRecorder
import android.util.Range
import android.util.Size
import kotlin.math.*

data class VideoMode(val size: Size, val fps: Int, val ae: Range<Int>) {
    val resolution: String get() = when(size.height) { 720 -> "720p"; 1080 -> "1080p"; 2160 -> "4K"; else -> "${size.height}p" }
    val label: String get() = "$resolution · ${if(ae.lower == fps) "" else "hasta "}$fps FPS"
}
data class Lens(val id: String, val front: Boolean, val focal: Float, val angle: Double, val zoom: Range<Float>, val exposure: Range<Int>, val evStep: Float, val flash: Boolean, val stabilization: Boolean, val opticalStab: Boolean, val af: IntArray, val sensorOrientation: Int, val jpeg: List<Size>, val previews: List<Size>, val videos: List<VideoMode>, val physical: List<String>, val physicalAngles: List<Double>, val level: String, val ratioControl: Boolean, val activeArray: Rect?) {
    val name get() = "${if(front) "Frontal" else "Trasera"} · ID $id"
}
object Hardware {
    private fun angle(c: CameraCharacteristics): Double {
        val w = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width ?: return 0.0
        val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull() ?: return 0.0
        return if(f > 0) Math.toDegrees(2 * atan(w.toDouble() / (2 * f))) else 0.0
    }
    fun scan(manager: CameraManager): List<Lens> = manager.cameraIdList.mapNotNull { id -> runCatching {
        val c = manager.getCameraCharacteristics(id)
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return@mapNotNull null
        val facing = c.get(CameraCharacteristics.LENS_FACING)
        if(facing != CameraCharacteristics.LENS_FACING_BACK && facing != CameraCharacteristics.LENS_FACING_FRONT) return@mapNotNull null
        val jpeg = (map.getOutputSizes(ImageFormat.JPEG) ?: emptyArray()).sortedByDescending { it.width.toLong()*it.height }
        val previews = (map.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()).toList()
        if(jpeg.isEmpty() || previews.isEmpty()) return@mapNotNull null
        val fpsRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && it.supportedTypes.any { t -> t.equals("video/avc",true) } }
        val sizes = (map.getOutputSizes(MediaRecorder::class.java) ?: emptyArray()).filter { (it.width to it.height) in listOf(1280 to 720,1920 to 1080,2560 to 1440,3840 to 2160) }
        val modes = sizes.flatMap { s -> listOf(24,30,60).mapNotNull { fps ->
            val range = fpsRanges.filter { it.upper == fps }.sortedByDescending { it.lower }.firstOrNull() ?: return@mapNotNull null
            val duration = runCatching { map.getOutputMinFrameDuration(MediaRecorder::class.java,s) }.getOrDefault(0L)
            if(!CapabilityPolicy.validCadence(fps,range.lower,range.upper,duration)) return@mapNotNull null
            val enc = codecs.any { codec -> runCatching { codec.getCapabilitiesForType("video/avc").videoCapabilities.areSizeAndRateSupported(s.width,s.height,fps.toDouble()) }.getOrDefault(false) }
            val previewOk = fps <= 30 || previews.any { p -> p.width <= 1920 && p.height <= 1440 && runCatching { val d=map.getOutputMinFrameDuration(SurfaceTexture::class.java,p); d==0L || d<=1_000_000_000.0/fps*1.015 }.getOrDefault(false) }
            if(!enc || !previewOk) null else VideoMode(s,fps,range)
        }}.sortedWith(compareBy<VideoMode>{it.size.height}.thenBy{it.fps})
        val physical = c.physicalCameraIds.toList().sorted()
        val zoom = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: Range(1f, max(1f,c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f))
        val level = when(c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) { 0 -> "LIMITED"; 1 -> "FULL"; 2 -> "LEGACY"; 3 -> "LEVEL_3"; 4 -> "EXTERNAL"; else -> "Desconocido" }
        Lens(id,facing==CameraCharacteristics.LENS_FACING_FRONT,c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f, angle(c), zoom,c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0,0),c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f,c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)==true,c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)==true,c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)==true,c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf(),c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,jpeg,previews,modes,physical,physical.mapNotNull { p -> runCatching { angle(manager.getCameraCharacteristics(p)) }.getOrNull() },level,c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)!=null,c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE))
    }.getOrNull() }
    fun preferredVideo(lens: Lens): VideoMode? = lens.videos.firstOrNull { it.size.height==1080 && it.fps==60 } ?: lens.videos.firstOrNull { it.size.height==1080 && it.fps==30 } ?: lens.videos.firstOrNull { it.fps==30 } ?: lens.videos.firstOrNull()
    fun preview(lens: Lens, target: Size, fps: Int, manager: CameraManager): Size {
        val map = manager.getCameraCharacteristics(lens.id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val ratio = target.width.toDouble()/target.height
        val candidates = lens.previews.filter { it.width<=1920 && it.height<=1440 && (fps<=30 || runCatching { val d=map?.getOutputMinFrameDuration(SurfaceTexture::class.java,it) ?: 0L; d==0L || d<=1_000_000_000.0/fps*1.015 }.getOrDefault(false)) }
        return (candidates.ifEmpty { lens.previews.filter { it.width<=1920 } }.ifEmpty { lens.previews }).sortedWith(compareBy<Size>{ abs(it.width.toDouble()/it.height-ratio) }.thenByDescending { it.width.toLong()*it.height }).first()
    }
}
