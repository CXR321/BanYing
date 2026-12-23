package dev.cxr.arc

import android.graphics.Bitmap
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.os.SystemClock
import android.view.Choreographer
import java.nio.ByteBuffer

/** All texture and vsync work stays on the cinema EGL thread. */
internal class PanGpu(private val compile:(String)->Int,private val swap:()->Unit,private val restore:()->Unit,private val fail:(Throwable)->Unit) {
    private val textures=IntArray(2)
    private var program=0
    private var shot:PanShot?=null
    private var at=0L
    private var ms=0
    private var speed=0f
    private var frames=0
    private var began=0L
    private var cadence:PanCadence?=null
    private var previous=Double.NEGATIVE_INFINITY
    private fun report(){
        if(frames>0)android.util.Log.i("BanPan","drawn=$frames elapsedMs=${SystemClock.elapsedRealtime()-began}")
        frames=0
    }
    private var queued=false
    var drawing=false
        private set
    private val clock=Choreographer.getInstance()
    private val callback=Choreographer.FrameCallback{queued=false;try{draw()}catch(e:Exception){fail(e)}}
    fun load(next:PanShot?,bitmap:Bitmap?){
        clear()
        if(next==null || bitmap==null)return
        try{
            if(program==0){
                program=compile(FRAG)
                glGenTextures(2,textures,0)
            }
            glUseProgram(program)
            fun loc(s:String)=glGetUniformLocation(program,s)
            glUniform2f(loc("size"),bitmap.width.toFloat(),bitmap.height.toFloat())
            glUniform1i(loc("vertical"),next.axis)
            glUniform1i(loc("simplePan"),if(next.matrix.withIndex().all{(i,v)->v==(if(i==0||i==3)1f else 0f)})1 else 0)
            glUniform2fv(loc("coeff[0]"),20,next.matrix,0)
            for(i in 0..1){
                glActiveTexture(GL_TEXTURE0+i)
                glBindTexture(GL_TEXTURE_2D,textures[i])
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
                if(i==0)GLUtils.texImage2D(GL_TEXTURE_2D,0,bitmap,0)
                else {
                    val data=next.gain.ifEmptyBytes()
                    val buf=ByteBuffer.allocateDirect(data.size).apply{put(data);rewind()}
                    glTexImage2D(GL_TEXTURE_2D,0,GL_R8,240,135,0,GL_RED,GL_UNSIGNED_BYTE,buf)
                }
            }
            check(glGetError()==GL_NO_ERROR)
            cadence=PanCadence(next.start,next.end,next.fps)
            shot=next
        }finally{bitmap.recycle()}
    }
    private fun ByteArray.ifEmptyBytes()=if(isEmpty())ByteArray(32400){-1} else this
    fun tick(time:Int,rate:Float,stamp:Long){
        ms=time;speed=rate;at=stamp
        if(!queued && shot!=null && (speed<=0 || time>=shot!!.start-150)){
            queued=true;clock.postFrameCallback(callback)
        }
    }
    fun clear(release:Boolean=false){
        clock.removeFrameCallback(callback);queued=false;shot=null;cadence=null
        if(drawing){report();drawing=false;if(!release)restore()}
        if(program!=0){
            glDeleteTextures(2,textures,0)
            glDeleteProgram(program);program=0
        }
    }
    private fun draw(){
        val s=shot?:return
        val age=SystemClock.elapsedRealtime()-at
        val t=ms+age*speed.toDouble()
        if(speed<=0 || age>100 || t<s.start || t>=s.end){
            if(drawing){report();drawing=false;restore()}
            return
        }
        val sample=checkNotNull(cadence).sample(t)
        // Keep checking the playback clock every vsync. A repeated slot needs
        // neither a draw nor a buffer swap. Do not replay missed slots.
        if(drawing && sample<=previous && previous-t<100){
            queued=true;clock.postFrameCallback(callback)
            return
        }
        previous=sample
        glBindFramebuffer(GL_FRAMEBUFFER,0)
        glViewport(0,0,3840,2160)
        glUseProgram(program)
        for(i in 0..1){
            glActiveTexture(GL_TEXTURE0+i)
            glBindTexture(GL_TEXTURE_2D,textures[i])
        }
        glUniform1f(glGetUniformLocation(program,"pos"),s.position(sample))
        if(!drawing)android.util.Log.i("BanPan","canvas start ${s.start} at $t target=${2*s.fps} rampMs=${5000/s.fps}")
        if(!drawing)began=SystemClock.elapsedRealtime()
        frames++
        drawing=true
        swap()
        queued=true;clock.postFrameCallback(callback)
    }
    companion object {
        // The PC solves a fifth-order map from screen pixel centres to the painting.
        private const val FRAG="""#version 300 es
precision highp float;
in highp vec2 uv;
out vec4 color;
uniform highp sampler2D original;
uniform highp sampler2D feature;
uniform vec2 size;
uniform vec2 coeff[20];
uniform int vertical;
uniform int simplePan;
uniform float pos;
void main(){
 vec2 st=vec2(uv.x,1.0-uv.y);
 vec2 p=(st-0.5)*vec2(1.,0.5625);
 if(vertical==0)p=p.yx;
 vec2 q=p;
 if(simplePan==0){
 float a[6]; float b[6];
 a[0]=1.;b[0]=1.;
 for(int i=1;i<6;i++){a[i]=a[i-1]*p.x;b[i]=b[i-1]*p.y;}
 q=coeff[0]*p.x+coeff[1]*p.y;
 int j=2;
 for(int n=2;n<=5;n++)for(int i=0;i<=n;i++){q+=coeff[j++]*a[i]*b[n-i];}
 }
 q.y+=pos/960.;
 if(vertical==0)q=q.yx;
 vec2 xy=(q*960.+vec2(544.,334.))*2./size;
 vec3 sampleColor=texture(original,xy).rgb;
 float g=texture(feature,st).r;
 color=vec4(max(vec3(0.),(sampleColor+16./255.)*g-16./255.),1.);
}"""
    }
}
