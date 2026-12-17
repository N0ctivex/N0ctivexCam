package com.noctivex.camera
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.view.TextureView
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val Violet=Color(0xFFA970FF)
private val Panel=Color(0xFF141219)
private val White=Color(0xFFF5F1FA)
private val Red=Color(0xFFFF405D)
class MainActivity: ComponentActivity() {
    private lateinit var engine:CameraEngine
    override fun onCreate(savedInstanceState:Bundle?) { super.onCreate(savedInstanceState); engine=CameraEngine(this,GalleryStore(this)); setContent { MaterialTheme(colorScheme=darkColorScheme(primary=Violet,background=Color.Black,surface=Panel,onSurface=White,onBackground=White)) { Surface(Modifier.fillMaxSize(),color=Color.Black) { CameraApp(engine) } } } }
    override fun onStart() { super.onStart(); if(::engine.isInitialized && ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) engine.start() }
    override fun onStop() { if(::engine.isInitialized) engine.stop(); super.onStop() }
    override fun onDestroy() { if(::engine.isInitialized) engine.destroy(); super.onDestroy() }
}
@Composable private fun CameraApp(e:CameraEngine) {
    val ctx=LocalContext.current
    var permission by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) }
    var page by remember { mutableStateOf("camera") }
    var selected by remember { mutableStateOf<Entry?>(null) }
    val cameraPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> permission=granted; if(granted) e.start() }
    val audioPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if(e.ready && e.video && !e.recording) e.shutter(granted) else e.report(if(granted) "Micrófono autorizado; pulsa grabar" else "Micrófono no autorizado; vuelve a pulsar grabar") }
    LaunchedEffect(Unit) { if(!permission) cameraPermission.launch(Manifest.permission.CAMERA) }
    val snackbar=remember { SnackbarHostState() }
    LaunchedEffect(e.message) { if(e.message.isNotEmpty()) { snackbar.showSnackbar(e.message,duration=SnackbarDuration.Short); e.clearMessage() } }
    BackHandler(page!="camera" || selected!=null || e.recording) { if(selected!=null) selected=null else if(e.recording) e.shutter(false) else page="camera" }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        if(!permission) Column(Modifier.align(Alignment.Center).padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally) { Text("N0ctivexCam",fontSize=28.sp,fontWeight=FontWeight.Bold); Spacer(Modifier.height(16.dp)); Text("La cámara necesita permiso para capturar fotos y videos. No se solicita acceso a toda tu galería."); Spacer(Modifier.height(16.dp)); Button(onClick={ cameraPermission.launch(Manifest.permission.CAMERA) }) { Text("Permitir cámara") }; TextButton(onClick={ ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+ctx.packageName))) }) { Text("Abrir permisos del sistema") } }
        else when(page) {
            "settings" -> Settings(e){page="camera"}
            "gallery" -> Gallery(e,selected,{selected=it},{ if(selected!=null) selected=null else page="camera" })
            else -> CameraScreen(e,{page="settings"},{page="gallery"}) {
                val granted=ContextCompat.checkSelfPermission(ctx,Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
                if(e.video && !e.recording && e.mic && !granted) audioPermission.launch(Manifest.permission.RECORD_AUDIO) else e.shutter(granted)
            }
        }
        SnackbarHost(snackbar,Modifier.align(Alignment.TopCenter).padding(top=64.dp))
    }
}
@Composable private fun CameraScreen(e:CameraEngine, settings:()->Unit, gallery:()->Unit, shutter:()->Unit) {
    val l=e.lens
    DisposableEffect(Unit) { onDispose { e.detach() } }
    Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=settings,enabled=!e.locked) { Icon(Icons.Default.Settings,"Ajustes") }
            Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) { Text("N0ctivexCam",fontSize=17.sp,fontWeight=FontWeight.SemiBold,letterSpacing=1.sp); Text(if(e.video) e.mode?.label ?: "VIDEO" else e.photoSize?.let { "${it.width} × ${it.height} · JPG" } ?: "FOTO",fontSize=11.sp,color=Color.Gray) }
            IconButton(onClick={e.toggleFlash()},enabled=l?.flash==true && !e.busy) { Icon(if(e.flash) Icons.Default.FlashOn else Icons.Default.FlashOff,"Flash",tint=if(e.flash) Violet else White) }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Color.Black),contentAlignment=Alignment.Center) {
            val w=minOf(maxWidth,maxHeight*e.previewRatio)
            val h=w/e.previewRatio
            Box(Modifier.size(w,h).clip(RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center) {
                AndroidView(factory={ context -> TextureView(context).also { e.attach(it) } },modifier=Modifier.fillMaxSize(),update={ PovProjection.preview(it,e.wideDigital) })
                if(e.grid) Canvas(Modifier.fillMaxSize()) { for(i in 1..2) { drawLine(Color.White.copy(alpha=.45f),Offset(size.width*i/3,0f),Offset(size.width*i/3,size.height),1.dp.toPx()); drawLine(Color.White.copy(alpha=.45f),Offset(0f,size.height*i/3),Offset(size.width,size.height*i/3),1.dp.toPx()) } }
                if(e.processing) Column(Modifier.background(Color.Black.copy(alpha=.75f)).padding(16.dp),horizontalAlignment=Alignment.CenterHorizontally) { CircularProgressIndicator(); Text("Procesando video POV…") }
                if(e.countdown>0) Text(e.countdown.toString(),fontSize=80.sp,fontWeight=FontWeight.Bold,color=White)
                if(!e.ready && !e.recording) { if(e.busy) CircularProgressIndicator() else Column(horizontalAlignment=Alignment.CenterHorizontally) { Text("Cámara no disponible"); OutlinedButton(onClick={e.retry()}) { Text("Reintentar") } } }
                if(e.recording) Row(Modifier.align(Alignment.TopCenter).padding(12.dp).clip(CircleShape).background(Color.Black.copy(alpha=.7f)).padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) { Box(Modifier.size(9.dp).background(Red,CircleShape)); Spacer(Modifier.width(8.dp)); Text("${if(e.paused) "PAUSA" else "REC"} %02d:%02d".format(e.elapsed/60,e.elapsed%60),fontWeight=FontWeight.Bold) }
                if(e.wideDigital) Text("0.5x POV DIGITAL · NO ÓPTICO",Modifier.align(Alignment.BottomCenter).background(Color.Black.copy(alpha=.7f)).padding(6.dp),fontSize=10.sp,color=Violet)
            }
        }
        if(l!=null && l.exposure.lower!=l.exposure.upper) Row(Modifier.fillMaxWidth().padding(horizontal=24.dp),verticalAlignment=Alignment.CenterVertically) { Icon(Icons.Default.WbSunny,"Exposición",Modifier.size(19.dp),tint=Violet); Slider(value=e.exposure.toFloat(),onValueChange={e.changeExposure(it.roundToInt())},valueRange=l.exposure.lower.toFloat()..l.exposure.upper.toFloat(),modifier=Modifier.weight(1f),enabled=e.ready && !e.busy); Text("%+.1f EV".format(e.exposure*l.evStep),fontSize=11.sp) }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
            if(l?.front==false) { ZoomChip("0.5x",e.wideDigital || e.zoom<1f || (e.opticalHalf && l==e.wideRear),!e.locked){e.selectHalf()} }
            Spacer(Modifier.width(8.dp)); ZoomChip("1x",e.zoom==1f && !e.wideDigital && (l?.front==true || l==e.mainRear),l!=null && !e.locked){e.selectNormal(1f)}; Spacer(Modifier.width(8.dp)); ZoomChip("2x",e.zoom==2f,(if(l?.front==false) e.mainRear else l)?.zoom?.upper?.let { it>=2f }==true && !e.locked){e.selectNormal(2f)}
        }
        if(l?.front==false && !e.opticalHalf) Text("0.5x · POV digital",fontSize=10.sp,color=Color.Gray,modifier=Modifier.padding(top=4.dp))
        Row(Modifier.fillMaxWidth().padding(top=8.dp),horizontalArrangement=Arrangement.Center) { TextButton(onClick={e.changeVideo(false)},enabled=!e.locked) { Text("FOTO",color=if(!e.video) Violet else Color.Gray,fontWeight=FontWeight.Bold) }; TextButton(onClick={e.changeVideo(true)},enabled=!e.locked && e.videoModes.isNotEmpty()) { Text("VIDEO",color=if(e.video) Violet else Color.Gray,fontWeight=FontWeight.Bold) } }
        Row(Modifier.fillMaxWidth().padding(horizontal=28.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(Panel).clickable(enabled=!e.locked,onClick=gallery),contentAlignment=Alignment.Center) { val entry=e.entries.firstOrNull(); if(entry==null) Icon(Icons.Default.PhotoLibrary,"Galería") else Thumbnail(entry,Modifier.fillMaxSize()) }
            val color by animateColorAsState(if(e.video) Red else White,label="capture")
            Box(Modifier.size(80.dp).border(3.dp,color,CircleShape).padding(7.dp).clip(CircleShape).clickable(enabled=e.recording || e.countdown>0 || (e.ready && !e.busy && !e.processing),onClick=shutter),contentAlignment=Alignment.Center) { Box(Modifier.size(if(e.recording) 33.dp else 65.dp).background(color,if(e.recording) RoundedCornerShape(8.dp) else CircleShape)); if(e.countdown>0) Icon(Icons.Default.Close,"Cancelar temporizador",tint=Color.Black) }
            if(e.recording) IconButton(onClick={e.togglePause()},modifier=Modifier.size(52.dp)) { Icon(if(e.paused) Icons.Default.PlayArrow else Icons.Default.Pause,"Pausar o reanudar") } else IconButton(onClick={e.flip()},enabled=!e.locked,modifier=Modifier.size(52.dp)) { Icon(Icons.Default.Cameraswitch,"Cambiar cámara") }
        }
    }
}
@Composable private fun ZoomChip(label:String,active:Boolean,enabled:Boolean,onClick:()->Unit) { Box(Modifier.clip(CircleShape).background(if(active) Violet else Panel).clickable(enabled=enabled,onClick=onClick).padding(horizontal=15.dp,vertical=9.dp),contentAlignment=Alignment.Center) { Text(label,fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=if(!enabled) Color.Gray else if(active) Color.Black else White) } }
@Composable private fun Header(title:String,back:()->Unit) { Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically) { IconButton(onClick=back) { Icon(Icons.Default.ArrowBack,"Volver") }; Text(title,fontSize=22.sp,fontWeight=FontWeight.Bold) } }
@Composable private fun <T> Choice(title:String,current:T?,items:List<T>,label:(T)->String,choose:(T)->Unit) { var expanded by remember { mutableStateOf(false) }; Column(Modifier.fillMaxWidth().padding(vertical=5.dp)) { Text(title,color=Color.Gray,fontSize=13.sp); Box { OutlinedButton(onClick={expanded=true},enabled=items.isNotEmpty(),modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp)) { Text(current?.let(label) ?: "No disponible",Modifier.weight(1f)); Icon(Icons.Default.ArrowDropDown,null) }; DropdownMenu(expanded=expanded,onDismissRequest={expanded=false},modifier=Modifier.heightIn(max=360.dp)) { items.forEach { item -> DropdownMenuItem(text={Text(label(item))},onClick={expanded=false;choose(item)}) } } } } }
@Composable private fun Toggle(title:String,value:Boolean,enabled:Boolean=true,change:(Boolean)->Unit) { Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically) { Text(title,Modifier.weight(1f),color=if(enabled) White else Color.Gray); Switch(checked=value,onCheckedChange=change,enabled=enabled) } }
@Composable private fun Settings(e:CameraEngine,back:()->Unit) {
    Column(Modifier.fillMaxSize()) { Header("Ajustes",back); Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=8.dp)) {
        val l=e.lens
        Text("CAPTURA",color=Violet,fontWeight=FontWeight.Bold,fontSize=12.sp)
        Choice("Cámara",l,e.lenses,{it.name}){e.selectLens(it)}
        Choice("Resolución JPG",e.photoSize,l?.jpeg ?: emptyList(),{"${it.width} × ${it.height} (${String.format(java.util.Locale.US,"%.1f",it.width.toLong()*it.height/1e6)} MP)"}){e.selectPhoto(it)}
        Text("Calidad JPEG · ${e.jpegQuality}%"); Slider(e.jpegQuality.toFloat(),{e.setQuality(it.roundToInt())},valueRange=50f..100f)
        Choice("Temporizador",e.timer,listOf(0,3,10),{if(it==0) "Desactivado" else "$it segundos"}){e.changeTimer(it)}
        Toggle("Cuadrícula",e.grid){e.changeGrid(it)}; Toggle("Sonido de captura",e.sound){e.changeSound(it)}
        HorizontalDivider(Modifier.padding(vertical=12.dp)); Text("VIDEO",color=Violet,fontWeight=FontWeight.Bold,fontSize=12.sp)
        val modes=e.videoModes; val resolution=e.mode?.size
        Choice("Resolución de video",resolution,modes.map { it.size }.distinct(),{"${it.width} × ${it.height}"}){ s -> modes.filter { it.size==s }.let { list -> (list.firstOrNull { it.fps==e.mode?.fps } ?: list.firstOrNull { it.fps==30 } ?: list.firstOrNull())?.let { e.selectMode(it) } } }
        Choice("Fotogramas por segundo",e.mode,modes.filter { it.size==resolution },{"${if(it.ae.lower==it.fps) "" else "Hasta "}${it.fps} FPS"}){e.selectMode(it)}
        Toggle("Estabilización",e.stabilization,l?.let {it.stabilization || it.opticalStab}==true){e.setStab(it)}; Toggle("Micrófono",e.mic){e.changeMic(it)}
        Toggle("Guardar en galería del sistema",e.publicSave){e.setPublic(it)}; Text(if(e.publicSave) "Pictures / Movies · N0ctivexCam" else "Almacenamiento privado de la app. Se elimina al desinstalar.",fontSize=12.sp,color=Color.Gray)
        HorizontalDivider(Modifier.padding(vertical=12.dp)); Text("DIAGNÓSTICO CAMERA2",color=Violet,fontWeight=FontWeight.Bold,fontSize=12.sp)
        Text("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"); Text("Cámaras accesibles: ${e.lenses.size}"); Text("0.5x óptico: ${if(e.opticalHalf) "candidato anunciado por hardware" else "no detectado"}")
        e.lenses.forEach { cam -> Spacer(Modifier.height(10.dp)); Text(cam.name,fontWeight=FontWeight.Bold); Text("Nivel ${cam.level} · focal ${cam.focal} mm · FOV H ≈ ${cam.angle.roundToInt()}° · zoom ${cam.zoom.lower}–${cam.zoom.upper}x"); Text("IDs físicos: ${cam.physical.joinToString().ifEmpty { "no publicados" }} · FOV: ${cam.physicalAngles.joinToString { "${it.roundToInt()}°" }}"); Text("EIS ${cam.stabilization} · OIS ${cam.opticalStab}"); Text("Video candidato: ${cam.videos.joinToString { it.label }.ifEmpty { "ninguno" }}",fontSize=12.sp,color=Color.Gray) }
        Spacer(Modifier.height(20.dp)); Text("Los modos se calculan con Camera2 y el codificador H.264; la sesión real puede rechazar una combinación. El FPS efectivo depende también de luz y temperatura. El POV digital modifica la perspectiva sin crear un campo óptico mayor. La foto POV se limita a 12 MP; el video se exporta al terminar. La vista previa del efecto requiere Android 13.",fontSize=12.sp,color=Color.Gray); Spacer(Modifier.height(24.dp))
    } }
}
@Composable private fun Thumbnail(entry:Entry,modifier:Modifier=Modifier) { val ctx=LocalContext.current; var bitmap by remember(entry.uri) { mutableStateOf<Bitmap?>(null) }; LaunchedEffect(entry.uri) { bitmap=withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.loadThumbnail(entry.uri,Size(320,320),null) }.getOrElse { if(entry.video) runCatching { val r=android.media.MediaMetadataRetriever(); try { r.setDataSource(ctx,entry.uri); r.getScaledFrameAtTime(0,android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,320,320) } finally { r.release() } }.getOrNull() else runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver,entry.uri)) { decoder,info,_ -> decoder.setTargetSampleSize(maxOf(1,maxOf(info.size.width,info.size.height)/320)); decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE } }.getOrNull() } } }; Box(modifier.background(Panel),contentAlignment=Alignment.Center) { bitmap?.let { Image(it.asImageBitmap(),entry.name,Modifier.fillMaxSize(),contentScale=ContentScale.Crop) } ?: Icon(if(entry.video) Icons.Default.PlayCircle else Icons.Default.Image,entry.name); if(entry.video) Icon(Icons.Default.PlayCircle,"Video",tint=White,modifier=Modifier.align(Alignment.BottomEnd).padding(5.dp)) } }
@Composable private fun Gallery(e:CameraEngine,selected:Entry?,select:(Entry?)->Unit,back:()->Unit) {
    val ctx=LocalContext.current; var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) { Header(if(selected==null) "Galería" else "Archivo",back)
        if(selected==null) { if(e.entries.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) { Text("Todavía no hay capturas",color=Color.Gray) } else LazyVerticalGrid(GridCells.Fixed(3),contentPadding=PaddingValues(8.dp),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) { items(e.entries,key={it.uri.toString()}) { entry -> Thumbnail(entry,Modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).clickable { select(entry) }) } } }
        else { if(selected.video) { AndroidView(factory={context -> VideoView(context).apply { setVideoURI(selected.uri); setMediaController(MediaController(context).also { it.setAnchorView(this) }); setOnErrorListener { _,_,_ -> e.report("No se pudo reproducir este video");true }; setOnPreparedListener { start() } } },modifier=Modifier.weight(1f).fillMaxWidth(),onRelease={it.stopPlayback()}); var info by remember(selected.uri) { mutableStateOf("Leyendo metadatos…") }; LaunchedEffect(selected.uri) { info=withContext(Dispatchers.IO){e.gallery.videoInfo(selected)} }; Text(info,Modifier.padding(16.dp)) }
            else { var bitmap by remember(selected.uri) { mutableStateOf<Bitmap?>(null) }; LaunchedEffect(selected.uri) { bitmap=withContext(Dispatchers.IO) { runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver,selected.uri)) { decoder, info, _ -> val sample=maxOf(1,(maxOf(info.size.width,info.size.height)/2200)); decoder.setTargetSampleSize(sample); decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE } }.getOrNull() } }; Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) { bitmap?.let { Image(it.asImageBitmap(),selected.name,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) } ?: Text("Cargando imagen / archivo no disponible") } }
            Text(selected.name,Modifier.padding(horizontal=16.dp),fontSize=12.sp,color=Color.Gray)
            Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.SpaceEvenly) { OutlinedButton(onClick={runCatching { val send=Intent(Intent.ACTION_SEND).apply { type=if(selected.video) "video/mp4" else "image/jpeg"; putExtra(Intent.EXTRA_STREAM,selected.uri); clipData=android.content.ClipData.newRawUri(selected.name,selected.uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }; ctx.startActivity(Intent.createChooser(send,"Compartir")) }.onFailure { e.report("No se pudo compartir") } }) { Icon(Icons.Default.Share,null); Spacer(Modifier.width(5.dp)); Text("Compartir") }; OutlinedButton(onClick={confirm=true}) { Icon(Icons.Default.Delete,null); Spacer(Modifier.width(5.dp)); Text("Eliminar") } }
        }
    }
    if(confirm && selected!=null) AlertDialog(onDismissRequest={confirm=false},title={Text("Eliminar archivo")},text={Text("Esta acción elimina el archivo de forma permanente.")},confirmButton={TextButton(onClick={e.delete(selected);confirm=false;select(null)}){Text("Eliminar")}},dismissButton={TextButton(onClick={confirm=false}){Text("Cancelar")}})
}
