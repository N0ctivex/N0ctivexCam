package com.noctivex.camera

import android.content.*
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class Entry(val uri: Uri, val name: String, val video: Boolean, val privateFile: Boolean)
class GalleryStore(private val context: Context) {
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("captures",Context.MODE_PRIVATE)
    data class Output(val entry: Entry, val fd: ParcelFileDescriptor)
    @Synchronized fun entries(): List<Entry> = runCatching { val a=JSONArray(prefs.getString("items","[]") ?: "[]"); (0 until a.length()).map { i -> val o=a.getJSONObject(i); Entry(Uri.parse(o.getString("uri")),o.getString("name"),o.getBoolean("video"),o.getBoolean("private")) } }.getOrDefault(emptyList())
    @Synchronized private fun save(items: List<Entry>) { val a=JSONArray(); items.forEach { a.put(JSONObject().put("uri",it.uri.toString()).put("name",it.name).put("video",it.video).put("private",it.privateFile)) }; prefs.edit().putString("items",a.toString()).commit() }
    fun create(video: Boolean, public: Boolean): Output {
        val name="N0ctivex_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.${if(video) "mp4" else "jpg"}"
        val uri = if(public) {
            val values=ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME,name); put(MediaStore.MediaColumns.MIME_TYPE,if(video) "video/mp4" else "image/jpeg"); put(MediaStore.MediaColumns.RELATIVE_PATH,(if(video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES)+"/N0ctivexCam"); put(MediaStore.MediaColumns.IS_PENDING,1) }
            resolver.insert(if(video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values) ?: error("MediaStore no disponible")
        } else { val dir=File(context.filesDir,"captures").apply { mkdirs() }; val f=File(dir,name).apply { createNewFile() }; FileProvider.getUriForFile(context,context.packageName+".files",f) }
        val entry=Entry(uri,name,video,!public)
        return try { Output(entry,resolver.openFileDescriptor(uri,"rw") ?: error("No se pudo abrir archivo")) } catch(e: Exception) { discard(entry); throw e }
    }
    @Synchronized fun publish(entry: Entry) { if(!entry.privateFile) resolver.update(entry.uri,ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) },null,null); save(listOf(entry)+entries().filter { it.uri!=entry.uri }) }
    fun discard(entry: Entry) { if(entry.privateFile) File(File(context.filesDir,"captures"),entry.name).delete() else resolver.delete(entry.uri,null,null) }
    @Synchronized fun delete(entry: Entry) { discard(entry); save(entries().filter { it.uri!=entry.uri }) }
    fun videoInfo(entry: Entry): String = runCatching { val ex=MediaExtractor(); try { ex.setDataSource(context,entry.uri,null); val format=(0 until ex.trackCount).map { ex.getTrackFormat(it) }.first { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true }; val w=format.getInteger(MediaFormat.KEY_WIDTH); val h=format.getInteger(MediaFormat.KEY_HEIGHT); val fps=if(format.containsKey(MediaFormat.KEY_FRAME_RATE)) runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toString() }.getOrDefault("?") else "?"; "$w × $h · $fps FPS (metadatos)" } finally { ex.release() } }.getOrDefault("Metadatos no disponibles")
}
