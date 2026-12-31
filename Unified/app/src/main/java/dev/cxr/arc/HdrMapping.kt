package dev.cxr.arc

// For SDR surfaces, convert HDR once
// before compositing, leaving UI, subtitles and SDR video untouched.
internal const val hdrShader="""#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in highp vec2 uv;
uniform mat4 transform;
uniform highp samplerExternalOES video;
uniform int transfer;
out vec4 color;

vec3 pq(vec3 s){
    vec3 p=pow(s,vec3(32.0/2523.0));
    return 10000.0*pow(max(p-0.8359375,0.0)/(18.8515625-18.6875*p),vec3(16384.0/2610.0));
}
vec3 hlg(vec3 s){
    vec3 l=mix(s*s/3.0,(exp((s-0.55991073)/0.17883277)+0.28466892)/12.0,greaterThan(s,vec3(0.5)));
    return 1000.0*l*pow(dot(l,vec3(0.2627,0.6780,0.0593)),0.2);
}
void main(){
    vec3 s=clamp(texture(video,(transform*vec4(uv,0.,1.)).xy).rgb,0.,1.);
    if(transfer==0){color=vec4(s,1.);return;}
    vec3 l=transfer==6?pq(s):hlg(s);
    // Linear BT.2020 to BT.709; roll off highlights by luminance.
    vec3 rgb=mat3(1.66049,-0.12455,-0.01815,
                 -0.58764,1.13290,-0.10058,
                 -0.07285,-0.00835,1.11873)*l;
    float y=dot(l,vec3(0.2627,0.6780,0.0593));
    float gain=1.0/(130.0+y);
    float gray=y*gain;
    vec3 chroma=rgb*gain-gray;
    float lo=min(min(chroma.r,chroma.g),chroma.b);
    float hi=max(max(chroma.r,chroma.g),chroma.b);
    float k=min(1.,min(gray/max(-lo,1e-6),(1.-gray)/max(hi,1e-6)));
    vec3 mapped=clamp(gray+k*chroma,0.,1.);
    color=vec4(mix(12.92*mapped,1.055*pow(mapped,vec3(1./2.4))-.055,greaterThan(mapped,vec3(.0031308))),1.);
}
"""

internal enum class HdrMode(val label:String){
    AUTO("自动"),NATIVE("原生 HDR·实验"),SDR("转 SDR")
}
internal fun hdrPreference(ctx:android.content.Context):HdrMode{
    val name=ctx.getSharedPreferences("cinema",0).getString("hdrMode",null)
    return HdrMode.entries.firstOrNull{it.name==name}?:HdrMode.AUTO
}
