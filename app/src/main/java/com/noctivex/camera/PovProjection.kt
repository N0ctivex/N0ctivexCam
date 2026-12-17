package com.noctivex.camera

import android.content.Context
import android.graphics.*
import android.os.Build
import android.opengl.GLES20
import android.view.TextureView
import androidx.annotation.RequiresApi
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.transformer.*
import java.io.File
import java.nio.ByteBuffer
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max

/** Boundary-preserving virtual wide-angle projection. No fabricated or extra scene content. */
object PovProjection {
    const val STRENGTH = 0.65f
    fun destination(x:Float,y:Float):Pair<Float,Float> {
        val r=max(abs(x),abs(y))
        val scale=1f/(1f+STRENGTH-STRENGTH*r)
        return x*scale to y*scale
    }
    fun jpeg(bytes:ByteArray,quality:Int):ByteArray {
        // Decode orientation into pixels; cap extreme resolutions to 12 MP to limit memory.
        val input=ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder,info,_ ->
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
            val pixels=info.size.width.toLong()*info.size.height
            if(pixels>12_000_000L) {
                val s=kotlin.math.sqrt(12_000_000.0/pixels)
                decoder.setTargetSize((info.size.width*s).toInt().coerceAtLeast(1),(info.size.height*s).toInt().coerceAtLeast(1))
            }
        }
        try {
            val w=input.width; val h=input.height; val n=64
            val result=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            try {
                val verts=FloatArray((n+1)*(n+1)*2)
                var i=0
                for(y in 0..n) for(x in 0..n) {
                    val p=destination(x*2f/n-1f,y*2f/n-1f)
                    verts[i++]=(p.first+1f)*w/2
                    verts[i++]=(p.second+1f)*h/2
                }
                Canvas(result).drawBitmapMesh(input,n,n,verts,0,null,0,Paint(Paint.FILTER_BITMAP_FLAG))
                return ByteArrayOutputStream().use { out -> check(result.compress(Bitmap.CompressFormat.JPEG,quality,out)); out.toByteArray() }
            } finally { result.recycle() }
        } finally { input.recycle() }
    }
    fun preview(view:TextureView,enabled:Boolean) {
        if(Build.VERSION.SDK_INT>=33) Preview33.apply(view,enabled)
    }
    @RequiresApi(33) private object Preview33 {
        private val states=java.util.WeakHashMap<TextureView,Boolean>()
        fun apply(view:TextureView,enabled:Boolean) {
            val previous=states.put(view,enabled)
            if(previous==null) view.addOnLayoutChangeListener { v,_,_,_,_,_,_,_,_ -> render(v as TextureView,states[v]==true) }
            if(previous!=enabled) render(view,enabled)
        }
        private fun render(view:TextureView,enabled:Boolean) {
            if(!enabled || view.width==0 || view.height==0) { view.setRenderEffect(null); return }
            runCatching {
                val s=RuntimeShader("""
                    uniform shader image;
                    uniform float2 extent;
                    half4 main(float2 coord) {
                        float2 p=coord/extent*2.0-1.0;
                        float r=max(abs(p.x),abs(p.y));
                        float2 src=p*(1.65/(1.0+0.65*r));
                        return image.eval((src+1.0)*0.5*extent);
                    }
                """.trimIndent())
                s.setFloatUniform("extent",view.width.toFloat(),view.height.toFloat())
                view.setRenderEffect(RenderEffect.createRuntimeShaderEffect(s,"image"))
            }
        }
    }
}

@UnstableApi
private class PovEffect:GlEffect {
    override fun toGlShaderProgram(context:Context,useHdr:Boolean):GlShaderProgram = PovShader(useHdr)
}
@UnstableApi
private class PovShader(hdr:Boolean):BaseGlShaderProgram(hdr,1) {
    private val program=GlProgram("""
        attribute vec4 position;
        varying vec2 uv;
        void main(){ gl_Position=position; uv=position.xy*0.5+0.5; }
    """.trimIndent(),"""
        precision highp float;
        uniform sampler2D frame;
        varying vec2 uv;
        void main(){
            vec2 p=uv*2.0-1.0;
            float r=max(abs(p.x),abs(p.y));
            vec2 src=p*(1.65/(1.0+0.65*r));
            gl_FragColor=texture2D(frame,src*0.5+0.5);
        }
    """.trimIndent())
    init { program.setBufferAttribute("position",floatArrayOf(-1f,-1f,0f,1f,1f,-1f,0f,1f,-1f,1f,0f,1f,1f,1f,0f,1f),4) }
    override fun configure(inputWidth:Int,inputHeight:Int)=Size(inputWidth,inputHeight)
    override fun drawFrame(inputTexId:Int,presentationTimeUs:Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform("frame",inputTexId,0)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4)
            GlUtil.checkGlError()
        } catch(e:Exception) { throw VideoFrameProcessingException(e) }
    }
    override fun release() { try { super.release() } finally { program.delete() } }
}

/** Export after recording; audio is preserved by Media3, with no uploads. */
@OptIn(UnstableApi::class)
class PovExporter(private val context:Context) {
    private var transformer:Transformer?=null
    private var temporary:File?=null
    fun start(source:android.net.Uri,onComplete:(File)->Unit,onFailure:(String)->Unit) {
        val file=File(context.cacheDir,"pov_"+java.util.UUID.randomUUID()+".mp4")
        temporary=file
        try {
            val edited=EditedMediaItem.Builder(MediaItem.fromUri(source)).setEffects(Effects(emptyList(),listOf(PovEffect()))).build()
            val t=Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264).addListener(object:Transformer.Listener {
                override fun onCompleted(composition:Composition,exportResult:ExportResult) { transformer=null; temporary=null; onComplete(file) }
                override fun onError(composition:Composition,exportResult:ExportResult,exportException:ExportException) { transformer=null; temporary=null; file.delete(); onFailure(exportException.message ?: "Error de exportación") }
            }).build()
            transformer=t
            t.start(edited,file.absolutePath)
        } catch(e:Exception) { transformer=null; temporary=null; file.delete(); onFailure(e.message ?: "Error de exportación") }
    }
    fun cancel() { runCatching { transformer?.cancel() }; transformer=null; temporary?.delete(); temporary=null }
}
