package com.noctivex.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.media.ImageReader
import android.media.MediaActionSound
import android.media.MediaRecorder
import android.os.*
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.*
import java.util.concurrent.Executors

class CameraEngine(private val context: Context, val gallery: GalleryStore) {
    private val manager=requireNotNull(context.getSystemService(CameraManager::class.java))
    private val main=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private val prefs=context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var lenses by mutableStateOf(emptyList<Lens>()); private set
    var lens by mutableStateOf<Lens?>(null); private set
    var video by mutableStateOf(false); private set
    var mode by mutableStateOf<VideoMode?>(null); private set
    var photoSize by mutableStateOf<Size?>(null); private set
    var zoom by mutableFloatStateOf(1f); private set
    var exposure by mutableIntStateOf(0); private set
    var flash by mutableStateOf(false); private set
    var stabilization by mutableStateOf(prefs.getBoolean("stab",true)); private set
    var grid by mutableStateOf(prefs.getBoolean("grid",false)); private set
    var timer by mutableIntStateOf(prefs.getInt("timer",0)); private set
    var jpegQuality by mutableIntStateOf(prefs.getInt("quality",95)); private set
    var sound by mutableStateOf(prefs.getBoolean("sound",true)); private set
    var publicSave by mutableStateOf(prefs.getBoolean("public",true)); private set
    var mic by mutableStateOf(prefs.getBoolean("mic",true)); private set
    var wideDigital by mutableStateOf(false); private set
    var processing by mutableStateOf(false); private set
    private val povExporter=PovExporter(context.applicationContext)
    private var pendingPov:Entry?=null
    private var recordPov=false
    var ready by mutableStateOf(false); private set
    var busy by mutableStateOf(false); private set
    var recording by mutableStateOf(false); private set
    var paused by mutableStateOf(false); private set
    var elapsed by mutableLongStateOf(0); private set
    var countdown by mutableIntStateOf(0); private set
    var message by mutableStateOf(""); private set
    var entries by mutableStateOf(gallery.entries()); private set
    var previewRatio by mutableFloatStateOf(3f/4f); private set
    private var view: TextureView?=null
    private var resumed=false
    private var device: CameraDevice?=null
    private var session: CameraCaptureSession?=null
    private var reader: ImageReader?=null
    private var previewSurface: Surface?=null
    private var request: CaptureRequest.Builder?=null
    private var recorder: MediaRecorder?=null
    private var output: GalleryStore.Output?=null
    private var generation=0
    private var sessionGeneration=0
    private var captureGeneration=0
    private var started=0L
    private var pauseStart=0L
    private var pauseTotal=0L
    private var capturePending=false
    private var captureSound: MediaActionSound?=null
    private val rejected=mutableStateListOf<Pair<String,VideoMode>>()
    val videoModes: List<VideoMode> get()=lens?.let { l -> l.videos.filter { (l.id to it) !in rejected } } ?: emptyList()
    val locked: Boolean get()=busy || recording || countdown>0 || processing
    val mainRear: Lens? get()=lenses.filter { !it.front }.let { rear -> rear.firstOrNull { it.id=="0" } ?: rear.maxByOrNull { it.jpeg.firstOrNull()?.let { s -> s.width.toLong()*s.height } ?: 0L } }
    val wideRear: Lens? get()=mainRear?.let { m -> lenses.filter { !it.front && it.id!=m.id && it.angle>=m.angle+12 }.maxByOrNull { it.angle } }
    val logicalWide: Boolean get()=lens?.let { l -> !l.front && l.zoom.lower<=0.5f && l.physicalAngles.size>=2 && (l.physicalAngles.maxOrNull() ?: 0.0)-(l.physicalAngles.minOrNull() ?: 0.0)>=12 }==true
    val opticalHalf: Boolean get()=mainRear?.let { m -> (m.zoom.lower<=0.5f && m.physicalAngles.size>=2 && (m.physicalAngles.maxOrNull() ?: 0.0)-(m.physicalAngles.minOrNull() ?: 0.0)>=12) || wideRear?.let { w -> CapabilityPolicy.nearHalf(m.angle,w.angle) }==true }==true
    fun report(text: String) { message=text }
    fun clearMessage() { message="" }
    fun start() { resumed=true; if(lenses.isEmpty()) { lenses=runCatching { Hardware.scan(manager) }.getOrElse { report("No se pudo consultar Camera2: ${it.message}"); emptyList() }; lens=mainRear ?: lenses.firstOrNull(); chooseDefaults(); if(lens==null) report("No se encontró una cámara accesible") }; open() }
    fun stop() { resumed=false; cancelCountdown(); closeCamera() }
    fun destroy() { stop(); povExporter.cancel(); pendingPov?.let { runCatching { gallery.publish(it) } }; pendingPov=null; captureSound?.release(); captureSound=null; io.shutdown() }
    fun attach(texture: TextureView) { if(view===texture) return; view=texture; texture.surfaceTextureListener=object:TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(s:SurfaceTexture,w:Int,h:Int) { if(view===texture) open() }
        override fun onSurfaceTextureSizeChanged(s:SurfaceTexture,w:Int,h:Int) {}
        override fun onSurfaceTextureDestroyed(s:SurfaceTexture):Boolean { if(view===texture) { view=null; closeCamera() }; return true }
        override fun onSurfaceTextureUpdated(s:SurfaceTexture) {}
    }; if(texture.isAvailable) open() }
    fun detach() { view=null; closeCamera() }
    private fun chooseDefaults() { val l=lens ?: return; photoSize=l.jpeg.firstOrNull(); mode=Hardware.preferredVideo(l)?.takeIf { it in videoModes } ?: videoModes.firstOrNull(); zoom=1f.coerceIn(l.zoom.lower,l.zoom.upper); exposure=0.coerceIn(l.exposure.lower,l.exposure.upper); flash=false; wideDigital=false; if(mode==null) video=false }
    fun selectLens(l:Lens) { if(locked || l==lens) return; closeCamera(); lens=l; chooseDefaults(); open() }
    fun flip() { val l=lens ?: return; val next=if(l.front) mainRear else lenses.firstOrNull { it.front }; if(next!=null) selectLens(next) else report("No hay otra cámara disponible") }
    fun changeVideo(value:Boolean) { if(locked || value==video) return; if(value && videoModes.isEmpty()) { report("No se detectaron combinaciones de video compatibles"); return }; video=value; configurePreview() }
    fun selectMode(value:VideoMode) { if(locked || value !in videoModes) return; mode=value; if(video) configurePreview() }
    fun selectPhoto(value:Size) { if(locked || value !in (lens?.jpeg ?: emptyList())) return; photoSize=value; wideDigital=false; if(!video) configurePreview() }
    fun changeZoom(value:Float) { val l=lens ?: return; if(busy || countdown>0) return; if(value<1 && !logicalWide) return; wideDigital=false; zoom=value.coerceIn(l.zoom.lower,l.zoom.upper); updateRequest() }
    fun selectHalf() { if(locked) return; val m=mainRear ?: return; if(!opticalHalf) { digitalWide(); return }; if(m.zoom.lower<=0.5f && m.physicalAngles.size>=2 && (m.physicalAngles.maxOrNull() ?: 0.0)-(m.physicalAngles.minOrNull() ?: 0.0)>=12) { if(lens!=m) selectLens(m); zoom=0.5f; updateRequest() } else wideRear?.let { selectLens(it) } }
    fun selectNormal(value:Float) { if(locked) return; if(lens?.front==false && lens!=mainRear) mainRear?.let { selectLens(it) }; val l=lens ?: return; wideDigital=false; zoom=value.coerceIn(l.zoom.lower,l.zoom.upper); updateRequest() }
    // No synthesized pixels: switch to the widest advertised JPEG aspect ratio, at unity zoom.
    fun digitalWide() { if(locked) return; if(lens?.front==false && lens!=mainRear) mainRear?.let { selectLens(it) }; val l=lens ?: return; zoom=1f.coerceIn(l.zoom.lower,l.zoom.upper); wideDigital=true; report("POV digital: perspectiva simulada en foto y video"); updateRequest() }
    fun changeExposure(v:Int) { val l=lens ?: return; exposure=v.coerceIn(l.exposure.lower,l.exposure.upper); updateRequest() }
    fun toggleFlash() { if(lens?.flash!=true || busy) return; flash=!flash; updateRequest() }
    fun changeGrid(v:Boolean) { grid=v; prefs.edit().putBoolean("grid",v).apply() }
    fun changeTimer(v:Int) { timer=v; prefs.edit().putInt("timer",v).apply() }
    fun setQuality(v:Int) { jpegQuality=v.coerceIn(50,100); prefs.edit().putInt("quality",jpegQuality).apply() }
    fun changeSound(v:Boolean) { sound=v; prefs.edit().putBoolean("sound",v).apply() }
    fun setPublic(v:Boolean) { publicSave=v; prefs.edit().putBoolean("public",v).apply() }
    fun changeMic(v:Boolean) { mic=v; prefs.edit().putBoolean("mic",v).apply() }
    fun setStab(v:Boolean) { stabilization=v; prefs.edit().putBoolean("stab",v).apply(); updateRequest() }
    @SuppressLint("MissingPermission") private fun open() { val l=lens ?: return; if(!resumed || view?.isAvailable!=true || device!=null || busy) return; ready=false; busy=true; val ticket=++generation; try { manager.openCamera(l.id,object:CameraDevice.StateCallback(){
        override fun onOpened(c:CameraDevice) { if(ticket!=generation || !resumed || view?.isAvailable!=true) { c.close(); return }; device=c; busy=false; configurePreview() }
        override fun onDisconnected(c:CameraDevice) { c.close(); if(ticket==generation) { closeCamera(); report("Cámara desconectada. Pulsa reintentar.") } }
        override fun onError(c:CameraDevice,e:Int) { c.close(); if(ticket==generation) { closeCamera(); report("Error de cámara $e. Pulsa reintentar.") } }
    },main) } catch(e:Exception) { busy=false; report("No se pudo abrir la cámara: ${e.message}") } }
    fun retry() { if(recording) return; closeCamera(); if(lens==null) start() else open() }
    private fun closeSession() { ++sessionGeneration; runCatching { session?.stopRepeating() }; session?.close(); session=null; request=null; reader?.close(); reader=null; previewSurface?.release(); previewSurface=null; ready=false }
    private fun closeCamera() { ++generation; ++captureGeneration; cancelCountdown(); if(recording || recorder!=null) finishRecording(false); closeSession(); device?.close(); device=null; busy=false; capturePending=false }
    private fun applyControls(b:CaptureRequest.Builder, record:Boolean, still:Boolean=false) { val l=lens ?: return
        b.set(CaptureRequest.CONTROL_MODE,CaptureRequest.CONTROL_MODE_AUTO)
        b.set(CaptureRequest.CONTROL_AE_MODE,if(still && flash && l.flash) CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH else CaptureRequest.CONTROL_AE_MODE_ON)
        val af=if(record) CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO else CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        if(l.af.contains(af)) b.set(CaptureRequest.CONTROL_AF_MODE,af) else if(l.af.contains(CaptureRequest.CONTROL_AF_MODE_AUTO)) b.set(CaptureRequest.CONTROL_AF_MODE,CaptureRequest.CONTROL_AF_MODE_AUTO)
        if(l.exposure.lower!=l.exposure.upper) b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,exposure)
        if(l.ratioControl) b.set(CaptureRequest.CONTROL_ZOOM_RATIO,zoom) else l.activeArray?.let { a -> val w=(a.width()/zoom).toInt(); val h=(a.height()/zoom).toInt(); val x=a.centerX()-w/2; val y=a.centerY()-h/2; b.set(CaptureRequest.SCALER_CROP_REGION,Rect(x,y,x+w,y+h)) }
        if(l.flash) b.set(CaptureRequest.FLASH_MODE,if(flash && !still) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
        if(l.stabilization) b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,if(record && stabilization) CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        if(l.opticalStab) b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,if(stabilization && !(record && l.stabilization)) CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON else CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
        if(record) mode?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,it.ae) }
    }
    private fun updateRequest() { val b=request ?: return; val s=session ?: return; runCatching { applyControls(b,recording || video); s.setRepeatingRequest(b.build(),null,main) }.onFailure { report("No se pudo ajustar la cámara: ${it.message}") } }
    private fun makePreview(target:Size, fps:Int): Surface { val l=lens ?: error("Cámara no disponible"); val t=view?.surfaceTexture ?: error("Vista no disponible"); val p=Hardware.preview(l,target,fps,manager); t.setDefaultBufferSize(p.width,p.height); previewRatio=if(l.sensorOrientation%180==90) p.height.toFloat()/p.width else p.width.toFloat()/p.height; return Surface(t).also { previewSurface=it } }
    private fun configurePreview() { val d=device ?: return; val l=lens ?: return; if(!resumed || view?.isAvailable!=true) return; closeSession(); busy=true; val ticket=sessionGeneration
        try { val target=if(video) mode?.size ?: l.jpeg.first() else photoSize ?: l.jpeg.first(); val p=makePreview(target,if(video) mode?.fps ?: 30 else 30); val surfaces=mutableListOf(p)
            if(!video) { val r=ImageReader.newInstance(target.width,target.height,ImageFormat.JPEG,2); reader=r; surfaces.add(r.surface); r.setOnImageAvailableListener({ onJpeg(it) },main) }
            val b=d.createCaptureRequest(if(video) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(p) }; applyControls(b,video)
            d.createCaptureSession(surfaces,object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(s:CameraCaptureSession) { if(ticket!=sessionGeneration || device!==d) { s.close(); return }; session=s; request=b; try { applyControls(b,video); s.setRepeatingRequest(b.build(),null,main); ready=true; busy=false } catch(e:Exception) { failPreview(e.message) } }
                override fun onConfigureFailed(s:CameraCaptureSession) { s.close(); if(ticket==sessionGeneration) failPreview("Combinación de superficies no admitida") }
            },main)
        } catch(e:Exception) { failPreview(e.message) }
    }
    private fun failPreview(detail:String?) { closeSession(); busy=false
        val v=mode; val l=lens
        if(video && v!=null && l!=null && (l.id to v) !in rejected) { rejected.add(l.id to v); mode=videoModes.firstOrNull { it.size.height==1080 && it.fps==30 } ?: videoModes.firstOrNull(); if(mode==null) video=false; report("Modo ${v.label} no disponible: $detail. Se eligió una alternativa."); configurePreview(); return }
        report("Vista previa no disponible: $detail. Prueba otra resolución o reintenta.")
    }
    fun shutter(audioGranted:Boolean) { if(processing) return; if(video) { if(recording) finishRecording(true) else if(ready && !busy) beginRecording(audioGranted); return }; if(countdown>0) { cancelCountdown(); return }; if(!ready || busy) return; if(timer==0) capture() else { countdown=timer; val ticket=++captureGeneration; fun tick(){ if(ticket!=captureGeneration || !resumed) return; if(--countdown<=0) { countdown=0; capture() } else main.postDelayed({tick()},1000) }; main.postDelayed({tick()},1000) } }
    private fun cancelCountdown() { if(countdown>0) ++captureGeneration; countdown=0 }
    private fun capture() { val d=device ?: return; val s=session ?: return; val r=reader ?: return; val l=lens ?: return; busy=true; capturePending=true; val ticket=++captureGeneration
        try { val b=d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply { addTarget(r.surface); set(CaptureRequest.JPEG_ORIENTATION, l.sensorOrientation); set(CaptureRequest.JPEG_QUALITY,jpegQuality.toByte()) }; applyControls(b,false,true); s.capture(b.build(),object:CameraCaptureSession.CaptureCallback(){ override fun onCaptureFailed(session:CameraCaptureSession,request:CaptureRequest,failure:CaptureFailure) { if(ticket==captureGeneration && capturePending) { busy=false; capturePending=false; report("No se pudo capturar la fotografía") } } },main); if(sound) runCatching { val snd=captureSound ?: MediaActionSound().also { captureSound=it }; snd.play(MediaActionSound.SHUTTER_CLICK) }; main.postDelayed({ if(ticket==captureGeneration && capturePending) { capturePending=false; busy=false; report("La cámara no devolvió la imagen") } },12000)
        } catch(e:Exception) { capturePending=false; busy=false; report("Error al capturar: ${e.message}") }
    }
    private fun onJpeg(r:ImageReader) { val image=runCatching { r.acquireNextImage() }.getOrNull() ?: return; val bytes=try { val b=image.planes[0].buffer; ByteArray(b.remaining()).also { b.get(it) } } finally { image.close() }; if(!capturePending || r!==reader) return; capturePending=false; val public=publicSave; val pov=wideDigital; val quality=jpegQuality; val ticket=captureGeneration; io.execute { var out:GalleryStore.Output?=null; val result=runCatching { val created=gallery.create(false,public); out=created; ParcelFileDescriptor.AutoCloseOutputStream(created.fd).use { it.write(if(pov) PovProjection.jpeg(bytes,quality) else bytes) }; gallery.publish(created.entry) }; if(result.isFailure) out?.let { runCatching { gallery.discard(it.entry) } }; main.post { entries=gallery.entries(); if(ticket==captureGeneration) busy=false; report(if(result.isSuccess) "Fotografía guardada" else "Error de guardado: ${result.exceptionOrNull()?.message}") } } }
    private fun beginRecording(audioGranted:Boolean) { val d=device ?: return; val l=lens ?: return; val v=mode ?: return; val thermal=(context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE); if(thermal>=PowerManager.THERMAL_STATUS_SEVERE) { report("Temperatura elevada. Espera a que se enfríe el teléfono."); return }; closeSession(); busy=true; recordPov=wideDigital; val ticket=sessionGeneration
        try { val out=gallery.create(true,publicSave); output=out; val rec=if(Build.VERSION.SDK_INT>=31) MediaRecorder(context) else MediaRecorder(); recorder=rec; val audio=mic && audioGranted
            if(audio) rec.setAudioSource(MediaRecorder.AudioSource.MIC); rec.setVideoSource(MediaRecorder.VideoSource.SURFACE); rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); rec.setOutputFile(out.fd.fileDescriptor); rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264); rec.setVideoSize(v.size.width,v.size.height); rec.setVideoFrameRate(v.fps); rec.setVideoEncodingBitRate((v.size.width.toLong()*v.size.height*v.fps*12/100).coerceIn(4_000_000,60_000_000).toInt()); if(audio) { rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC); rec.setAudioSamplingRate(48000); rec.setAudioEncodingBitRate(128000) }; rec.setOrientationHint(l.sensorOrientation); rec.setOnErrorListener { _,_,_ -> main.post { if(recorder===rec) { finishRecording(true); report("Error del grabador") } } }; rec.prepare()
            val p=makePreview(v.size,v.fps); val target=rec.surface; val b=d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply { addTarget(p); addTarget(target) }; applyControls(b,true)
            d.createCaptureSession(listOf(p,target),object:CameraCaptureSession.StateCallback(){
                override fun onConfigured(s:CameraCaptureSession) { if(ticket!=sessionGeneration || recorder!==rec || device!==d) { s.close(); return }; session=s; request=b; try { s.setRepeatingRequest(b.build(),null,main); rec.start(); recording=true; paused=false; busy=false; ready=true; started=SystemClock.elapsedRealtime(); pauseTotal=0; elapsed=0; clock(); if(mic && !audioGranted) report("Grabación sin audio: permiso de micrófono no concedido") } catch(e:Exception) { failRecording(v,e.message) } }
                override fun onConfigureFailed(s:CameraCaptureSession) { s.close(); if(ticket==sessionGeneration) failRecording(v,"Sesión rechazada por Camera2") }
            },main)
        } catch(e:Exception) { failRecording(v,e.message) }
    }
    private fun failRecording(v:VideoMode,reason:String?) { lens?.let { if((it.id to v) !in rejected) rejected.add(it.id to v) }; finishRecording(false); mode=videoModes.firstOrNull { it.size.height==1080 && it.fps==30 } ?: videoModes.firstOrNull(); if(mode==null) video=false; report("Modo ${v.label} rechazado: $reason. Selecciona otro modo."); configurePreview() }
    private fun clock() { if(!recording) return; elapsed=((if(paused) pauseStart else SystemClock.elapsedRealtime())-started-pauseTotal)/1000; if((context.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE)>=PowerManager.THERMAL_STATUS_SEVERE) { finishRecording(true); report("Grabación detenida por temperatura elevada"); return }; main.removeCallbacks(clockTask); main.postDelayed(clockTask,250) }
    private val clockTask=Runnable { clock() }
    fun togglePause() { val r=recorder ?: return; if(!recording) return; runCatching { if(paused) { r.resume(); pauseTotal+=SystemClock.elapsedRealtime()-pauseStart; paused=false } else { r.pause(); pauseStart=SystemClock.elapsedRealtime(); paused=true } }.onFailure { report("Pausa/reanudación no disponible: ${it.message}") } }
    private fun finishRecording(reopen:Boolean) { main.removeCallbacks(clockTask); val wasRecording=recording; recording=false; paused=false; ready=false; busy=true; val rec=recorder; recorder=null; val out=output; output=null; runCatching { session?.stopRepeating() }; val ok=wasRecording && runCatching { rec?.stop() ?: error("Sin grabador") }.isSuccess; closeSession(); runCatching { rec?.reset() }; runCatching { rec?.release() }; runCatching { out?.fd?.close() }; if(out!=null) { if(ok && recordPov && resumed) exportPov(out.entry) else { val result=runCatching { if(ok) gallery.publish(out.entry) else gallery.discard(out.entry) }; entries=gallery.entries(); if(wasRecording) report(if(ok && result.isSuccess) "Video guardado" else "Grabación demasiado breve o interrumpida; archivo descartado") } }; recordPov=false; busy=false; if(reopen && resumed) configurePreview() }
    private fun exportPov(original:Entry) {
        processing=true; pendingPov=original; report("Procesando perspectiva POV. Mantén la aplicación abierta.")
        povExporter.start(original.uri,{file ->
            var dest:GalleryStore.Output?=null
            val result=runCatching {
                val output=gallery.create(true,!original.privateFile); dest=output
                ParcelFileDescriptor.AutoCloseOutputStream(output.fd).use { sink -> file.inputStream().use { it.copyTo(sink) } }
                gallery.publish(output.entry)
            }
            file.delete()
            if(result.isSuccess) { runCatching { gallery.discard(original) }; report("Video POV guardado") }
            else { dest?.let { runCatching { gallery.discard(it.entry) } }; runCatching { gallery.publish(original) }; report("No se pudo aplicar POV; video original conservado") }
            pendingPov=null; processing=false; entries=gallery.entries()
        },{reason ->
            runCatching { gallery.publish(original) }; pendingPov=null; processing=false; entries=gallery.entries(); report("POV no aplicado; original conservado: $reason")
        })
    }
    fun delete(entry:Entry) { runCatching { gallery.delete(entry) }.onSuccess { entries=gallery.entries() }.onFailure { report("No se pudo eliminar: ${it.message}") } }
}
