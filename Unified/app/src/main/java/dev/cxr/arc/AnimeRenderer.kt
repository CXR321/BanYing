package dev.cxr.arc

import android.content.res.AssetManager
import android.graphics.SurfaceTexture
import android.hardware.DataSpace
import android.opengl.EGL14.*
import android.opengl.GLES30.*
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/** Single EGL owner. No readback, per-eye filtering or rendering at headset refresh rate. */
internal class AnimeRenderer(
    private val assets:AssetManager,private val target:Surface,
    private val onInput:(Surface)->Unit, private val onFirst:()->Unit,
    private val onError:(Throwable)->Unit,private val finished:()->Unit,
    private val sourceHeight:Int=1080,private val hdr:VideoProbe?=null,
    private val nativeHdr:Boolean=false
):Closeable {
    private val worker=HandlerThread("BanAnime4K").apply{start()}
    private val handler=Handler(worker.looper)
    private val closed=AtomicBoolean()
    private val pending=AtomicBoolean()
    private var display=EGL_NO_DISPLAY
    private var context=EGL_NO_CONTEXT
    private var window=EGL_NO_SURFACE
    private var source:SurfaceTexture?=null
    private var input:Surface?=null
    private val tex=IntArray(4)
    private val fbo=IntArray(3)
    private val matrix=FloatArray(16)
    private val tmp=IntArray(1)
    private var copy=0
    private var matrixLoc=0
    private var linear=0
    private var enhanced=true
    private var count=0
    private var since=0L
    private val passes=ArrayList<Int>()
    private val vertex="""#version 300 es
        out highp vec2 uv;
        void main(){
            uv=vec2((gl_VertexID<<1)&2,gl_VertexID&2);
            gl_Position=vec4(uv*2.-1.,0.,1.);
        }"""
    private val header="""#version 300 es
        precision highp float;
        in highp vec2 uv;
        out vec4 color;
        uniform highp sampler2D original;
        uniform highp sampler2D feature;
    """
    private fun shader(type:Int,src:String):Int {
        val id=glCreateShader(type)
        glShaderSource(id,src)
        glCompileShader(id)
        glGetShaderiv(id,GL_COMPILE_STATUS,tmp,0)
        check(tmp[0]==1){glGetShaderInfoLog(id)}
        return id
    }
    private fun program(src:String):Int {
        val p=glCreateProgram()
        for(s in intArrayOf(shader(GL_VERTEX_SHADER,vertex),shader(GL_FRAGMENT_SHADER,src))){
            glAttachShader(p,s)
            glDeleteShader(s)
        }
        glLinkProgram(p)
        glGetProgramiv(p,GL_LINK_STATUS,tmp,0)
        check(tmp[0]==1){glGetProgramInfoLog(p)}
        glUseProgram(p)
        glUniform1i(glGetUniformLocation(p,"original"),0)
        glUniform1i(glGetUniformLocation(p,"feature"),1)
        return p
    }
    // Only the four sequential 1080p convolutions and depth-to-space pass of CNN x2 S.
    private fun buildPrograms(){
        copy=program("""#version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision highp float;
            in highp vec2 uv;
            uniform mat4 transform;
            uniform highp samplerExternalOES video;
            out vec4 color;
            void main(){color=texture(video,(transform*vec4(uv,0.,1.)).xy);}
        """)
        matrixLoc=glGetUniformLocation(copy,"transform")
        linear=program(header+"void main(){color=texture(original,uv);}")
        val src=assets.open("anime4k/CNN_x2_S.glsl").bufferedReader().use{it.readText()}
        for(body in src.split("//!DESC").drop(1)){
            val glsl=buildString {
                append(header).append('\n')
                body.lineSequence().filter{it.startsWith("//!BIND ")}.forEach{
                    val b=it.substringAfter(" ").trim()
                    val sampler=if(b=="MAIN")"original" else "feature"
                    appendLine("#define ${b}_pos uv")
                    appendLine("#define ${b}_size vec2(1920.,${sourceHeight}.)")
                    appendLine("#define ${b}_pt (1./vec2(1920.,${sourceHeight}.))")
                    appendLine("#define ${b}_tex(x) texture($sampler,(x))")
                    appendLine("#define ${b}_texOff(x) texture($sampler,uv+(x)/vec2(1920.,${sourceHeight}.))")
                }
                appendLine(body.substringAfter('\n'))
                appendLine("void main(){color=hook();color.a=1.;}".takeIf{passes.size==4}
                    ?: "void main(){color=hook();}")
            }
            passes.add(program(glsl))
        }
        check(passes.size==5)
    }
    private fun init(){
        display=eglGetDisplay(EGL_DEFAULT_DISPLAY)
        check(eglInitialize(display,null,0,null,0))
        // EGL_KHR_gl_colorspace with EGL_EXT_gl_colorspace_bt2020_{pq,hlg}.
        val hlg=hdr?.transfer==7
        val space=if(hlg)0x3540 else 0x3340
        val keySpace=0x309D
        val bits=if(nativeHdr)10 else 8
        if(nativeHdr){
            val extension="EGL_EXT_gl_colorspace_bt2020_"+if(hlg)"hlg" else "pq"
            check(extension in eglQueryString(display,EGL_EXTENSIONS).split(' ')){extension}
        }
        val cfg=arrayOfNulls<android.opengl.EGLConfig>(1)
        check(eglChooseConfig(display,intArrayOf(EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,64,
            EGL_RED_SIZE,bits,EGL_GREEN_SIZE,bits,EGL_BLUE_SIZE,bits,EGL_ALPHA_SIZE,if(nativeHdr)2 else 8,EGL_NONE),0,cfg,0,1,tmp,0) && tmp[0]>0)
        context=eglCreateContext(display,cfg[0],EGL_NO_CONTEXT,intArrayOf(EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE),0)
        window=eglCreateWindowSurface(display,cfg[0],target,if(nativeHdr)intArrayOf(keySpace,space,EGL_NONE) else intArrayOf(EGL_NONE),0)
        check(window!=EGL_NO_SURFACE && eglMakeCurrent(display,window,window,context)){"EGL ${eglGetError()}"}
        fun size(key:Int):Int {check(eglQuerySurface(display,window,key,tmp,0));return tmp[0]}
        if(nativeHdr){
            check(size(keySpace)==space){"HDR colorspace rejected"}
            val rgb=listOf(GL_RED_BITS,GL_GREEN_BITS,GL_BLUE_BITS).map{glGetIntegerv(it,tmp,0);tmp[0]}
            check(rgb.all{it>=10}){"HDR precision $rgb"}
            // Force buffer allocation before handing a decoder this input.
            glClearColor(0f,0f,0f,1f)
            glClear(GL_COLOR_BUFFER_BIT)
            check(glGetError()==GL_NO_ERROR && eglSwapBuffers(display,window)){"HDR buffer rejected"}
            Log.i("BanHDR","EGL BT2020 space=$space bits=$rgb")
        }
        val w=size(EGL_WIDTH);val h=size(EGL_HEIGHT)
        Log.i(TAG,"EGL output ${w}x$h")
        if(hdr!=null){
            check(w==hdr.width&&h==hdr.height)
            copy=program(hdrShader)
            matrixLoc=glGetUniformLocation(copy,"transform")
        }else{
        check(w==3840 && h==sourceHeight*2){"Expected 4K surface"}
        buildPrograms()
        }
        glGenTextures(4,tex,0)
        if(hdr==null)glGenFramebuffers(3,fbo,0)
        for(i in (if(hdr==null)0 else 3)..3){
            val target=if(i==3)GL_TEXTURE_EXTERNAL_OES else GL_TEXTURE_2D
            glBindTexture(target,tex[i])
            val mode=if(i==1 || i==2)GL_NEAREST else GL_LINEAR
            glTexParameteri(target,GL_TEXTURE_MIN_FILTER,mode)
            glTexParameteri(target,GL_TEXTURE_MAG_FILTER,mode)
            glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
            glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            if(i==3)break
            glTexStorage2D(target,1,if(i==0)GL_RGBA8 else GL_RGBA16F,1920,sourceHeight)
            glBindFramebuffer(GL_FRAMEBUFFER,fbo[i])
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,target,tex[i],0)
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE)
        }
        check(glGetError()==GL_NO_ERROR)
        val st=SurfaceTexture(tex[3])
        source=st
        st.setDefaultBufferSize(hdr?.width?:1920,sourceHeight)
        st.setOnFrameAvailableListener({
            if(!closed.get() && pending.compareAndSet(false,true))handler.post(frame)
        },handler)
        val surface=Surface(st)
        input=surface
        if(!closed.get())onInput(surface)
    }
    private var pan:PanGpu?=null
    fun canvas(s:PanShot?,bitmap:android.graphics.Bitmap?){handler.post{guarded{
        if(s!=null && pan==null)pan=PanGpu(::program,{
            glDrawArrays(GL_TRIANGLES,0,3)
            check(glGetError()==GL_NO_ERROR && eglSwapBuffers(display,window))
        },{if(count>0)render()},{onError(it)})
        pan?.load(s,bitmap)
    }}}
    fun tick(ms:Int,speed:Float){
        val stamp=android.os.SystemClock.elapsedRealtime()
        handler.post{guarded{pan?.tick(ms,speed,stamp)}}
    }
    private val frame=Runnable{
        pending.set(false)
        guarded {
            val st=checkNotNull(source)
            glActiveTexture(GL_TEXTURE0)
            st.updateTexImage()
            val transfer=DataSpace.getTransfer(st.dataSpace)
            if(hdr!=null){
                val actual=when(transfer){
                    DataSpace.TRANSFER_ST2084->6
                    DataSpace.TRANSFER_HLG->7
                    0->hdr.transfer
                    else->0 // the decoder already converted the frame
                }
                if(count==0)Log.i("BanHDR","source="+hdr+" dataspace="+st.dataSpace+" transfer="+actual+" native="+nativeHdr)
                st.getTransformMatrix(matrix)
                glViewport(0,0,hdr.width,hdr.height)
                glUseProgram(copy)
                glUniform1i(glGetUniformLocation(copy,"transfer"),if(nativeHdr)0 else actual)
                glUniformMatrix4fv(matrixLoc,1,false,matrix,0)
                glBindTexture(GL_TEXTURE_EXTERNAL_OES,tex[3])
                glDrawArrays(GL_TRIANGLES,0,3)
                check(glGetError()==GL_NO_ERROR && eglSwapBuffers(display,window))
                count++
                return@guarded
            }
            check(transfer!=DataSpace.TRANSFER_ST2084 && transfer!=DataSpace.TRANSFER_HLG){"HDR"}
            st.getTransformMatrix(matrix)
            glBindFramebuffer(GL_FRAMEBUFFER,fbo[0])
            glViewport(0,0,1920,sourceHeight)
            glUseProgram(copy)
            glUniformMatrix4fv(matrixLoc,1,false,matrix,0)
            glBindTexture(GL_TEXTURE_EXTERNAL_OES,tex[3])
            glDrawArrays(GL_TRIANGLES,0,3)
            if(pan?.drawing!=true)render()
            count++
            if(count==1){since=System.nanoTime();onFirst()}
            if(count%120==0)Log.i(TAG,"frames=$count enhanced=$enhanced elapsedMs=${(System.nanoTime()-since)/1000000}")
        }
    }
    private fun render(){
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D,tex[0])
        glActiveTexture(GL_TEXTURE1)
        if(enhanced){
            glViewport(0,0,1920,sourceHeight)
            for(i in 0..3){
                glBindFramebuffer(GL_FRAMEBUFFER,fbo[1+i%2])
                glBindTexture(GL_TEXTURE_2D,tex[2-i%2])
                glUseProgram(passes[i])
                glDrawArrays(GL_TRIANGLES,0,3)
            }
            glBindTexture(GL_TEXTURE_2D,tex[2])
        }
        glBindFramebuffer(GL_FRAMEBUFFER,0)
        glViewport(0,0,3840,sourceHeight*2)
        glUseProgram(if(enhanced)passes[4] else linear)
        glDrawArrays(GL_TRIANGLES,0,3)
        check(glGetError()==GL_NO_ERROR && eglSwapBuffers(display,window)){"GPU output failed"}
    }
    fun compare(on:Boolean){handler.post{guarded{enhanced=on;if(count>0 && pan?.drawing!=true)render()}}}
    private inline fun guarded(block:()->Unit){
        if(!closed.get())try{block()}catch(e:Exception){onError(e)}
    }
    fun start(){handler.post{guarded{init()}}}
    override fun close(){
        if(!closed.compareAndSet(false,true))return
        handler.post{
            pan?.clear(true)
            source?.setOnFrameAvailableListener(null)
            input?.release()
            source?.release()
            if(display!=EGL_NO_DISPLAY){
                eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT)
                if(window!=EGL_NO_SURFACE)eglDestroySurface(display,window)
                if(context!=EGL_NO_CONTEXT)eglDestroyContext(display,context)
                eglReleaseThread()
                eglTerminate(display)
            }
            finished()
            worker.quitSafely()
        }
    }
    companion object { const val TAG="BanAnime4K" }
}
