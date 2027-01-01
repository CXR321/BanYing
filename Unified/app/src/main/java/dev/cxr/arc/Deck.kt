package dev.cxr.arc

import kotlin.math.roundToInt
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

private val mint=Color(0xfff6e4d4)
private val ink=Color(0xff101b24)
private val pale=Color(0xffdce6ee)
private fun time(ms:Int) = "%02d:%02d".format(ms/60000,ms/1000%60)
@Composable private fun Label(s:String,c:Color=pale,n:Int=20,mod:Modifier=Modifier){
    BasicText(s,mod,style=TextStyle(color=c,fontSize=n.sp),maxLines=1,overflow=TextOverflow.Ellipsis)
}
@Composable private fun Pill(s:String,on:Boolean=false,click:()->Unit){
    Box(Modifier.padding(horizontal=4.dp).clip(RoundedCornerShape(28.dp))
        .background(if(on) mint else Color(0x0bffffff)).clickable(onClick=click)
        .padding(horizontal=15.dp,vertical=13.dp)){
        Label(s,if(on) ink else pale)
    }
}
@Composable private fun ScreenSlider(
    name:String,label:String,value:Int,min:Int,max:Int,less:String,more:String,
    down:String,up:String,command:String,act:(String)->Unit
){
    val send by rememberUpdatedState(act)
    val linear=min<0
    val fraction=if(linear)(value-min).toFloat()/(max-min) else kotlin.math.ln(value.toFloat()/min)/kotlin.math.ln(max.toFloat()/min)
    var held by remember {mutableStateOf(false)}
    fun change(x:Float,w:Int){
        val f=(x/w).coerceIn(0f,1f)
        val n=if(linear)min+((max-min)*f).roundToInt() else (min*Math.pow(max.toDouble()/min,f.toDouble())).roundToInt()
        send("$command:$n")
    }
    fun release(){held=false;send("screenRelease")}
    Row(Modifier.fillMaxWidth().height(53.dp),verticalAlignment=Alignment.CenterVertically){
        Label(name,pale,20,Modifier.width(62.dp))
        Pill(less){act(down)}
        Canvas(Modifier.weight(1f).padding(horizontal=22.dp).height(50.dp)
            .pointerInput(command){detectTapGestures{change(it.x,size.width)}}
            .pointerInput(command){
                detectDragGestures(
                    onDragStart={held=true;send("screenDrag");change(it.x,size.width)},
                    onDragEnd={release()},onDragCancel={release()}
                ){p,_->p.consume();change(p.position.x,size.width)}
            }){
            val knob=Offset(fraction*size.width,center.y)
            drawLine(Color(0x40ffffff),Offset(0f,center.y),Offset(size.width,center.y),7.dp.toPx(),StrokeCap.Round)
            drawLine(mint,Offset(0f,center.y),knob,7.dp.toPx(),StrokeCap.Round)
            drawCircle(mint,if(held)15.dp.toPx() else 11.dp.toPx(),knob)
        }
        Pill(more){act(up)}
        Label(label,mint,20,Modifier.width(118.dp).padding(start=16.dp))
    }
}

@Composable internal fun Deck(sounds:()->List<dev.cxr.arc.Sound>,panLabel:String,hdrOutput:String,animeLabel:String,viaVlc:Boolean,moving:Boolean,title:String,subOn:Boolean, hasDm:Boolean, dmOn:Boolean, dmLabel:String, visible:Boolean, playing:Boolean, position:Int, duration:Int, message:String,
    zoom:Int, distance:Int, tilt:Int, curve:Int, speed:Float, settings:Boolean, playlist:Boolean, autoplay:Boolean, environment:Int,current:Int,trim:Int,
    titles:List<String>, select:(Int)->Unit,act:(String)->Unit, seek:(Float)->Unit){
    var browse by remember(current,playlist){ mutableIntStateOf(current) }
    var audio by remember(visible,title,duration){mutableStateOf(false)}
    var hdrMenu by remember(visible,title,settings,hdrOutput){mutableStateOf(false)}
    var more by remember(visible,settings,playlist){ mutableStateOf(false) }

    val submit by rememberUpdatedState(seek)
    var drag by remember(duration) { mutableStateOf<Float?>(null) }
    val frac=(drag ?: (position.toFloat()/duration.coerceAtLeast(1))).coerceIn(0f,1f)
    Box(Modifier.size(900.dp,346.dp),contentAlignment=Alignment.TopCenter){
        if(!visible) return@Box

        Column(Modifier.width(890.dp).clip(RoundedCornerShape(40.dp))
            .background(Brush.verticalGradient(listOf(Color(0xe3242430),Color(0xe011131d))))
            .border(1.dp,Color(0x35ffffff),RoundedCornerShape(40.dp)).padding(24.dp,14.dp),
            horizontalAlignment=Alignment.CenterHorizontally){
            if(audio){
                dev.cxr.arc.AudioMenu(sounds,act,viaVlc){audio=false}
                return@Column
            }
            if(settings && moving){
                dev.cxr.arc.MoveControls(act)
                return@Column
            }
            if(settings){
                ScreenSettings(zoom,distance,tilt,curve,environment,trim,null,act)
                return@Column
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Label("番映",mint,19)
                Label(message.ifBlank { dmLabel.ifBlank { title } },pale,19,Modifier.weight(1f).padding(horizontal=14.dp))
                if(titles.size>1)Pill("选集",playlist){act("list")}
                Pill("选片"){act("library")}
                Pill("音轨"){audio=true;act("tools")}
                Pill("收起"){act("hide")}
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                Label(time((frac*duration).toInt()),mint,18)
                Canvas(Modifier.weight(1f).padding(horizontal=16.dp).height(48.dp)
                    .pointerInput(duration) { detectTapGestures { if(duration>0)submit((it.x/size.width).coerceIn(0f,1f)) } }
                    .pointerInput(duration) {
                        detectDragGestures(onDragStart={ act("drag");drag=(it.x/size.width).coerceIn(0f,1f) },
                            onDragCancel={drag=null;act("release")},
                            onDragEnd={if(duration>0)drag?.let(submit);drag=null;act("release")}){change,_ ->
                            change.consume();drag=(change.position.x/size.width).coerceIn(0f,1f)
                        }
                    }){
                    val end=Offset(size.width*frac,center.y)
                    drawLine(Color(0x44ffffff),Offset(0f,center.y),Offset(size.width,center.y),6.dp.toPx(),StrokeCap.Round)
                    drawLine(mint,Offset(0f,center.y),end,6.dp.toPx(),StrokeCap.Round)
                    drawCircle(mint,if(drag==null) 9.dp.toPx() else 13.dp.toPx(),end)
                }
                Label(time(duration),pale,18)
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                Pill("银幕"){act("settings")}
                Pill("移动银幕"){act("move")}
                Spacer(Modifier.weight(1f))
                Pill("−10 秒"){act("back")}
                Box(Modifier.padding(horizontal=8.dp).size(58.dp).clip(RoundedCornerShape(50))
                    .background(mint).clickable{act("play")},contentAlignment=Alignment.Center){
                    Canvas(Modifier.size(24.dp)){
                        val w=size.width
                        if(playing) for(x in listOf(.32f,.68f)) drawLine(ink,Offset(x*w,.1f*w),Offset(x*w,.9f*w),.19f*w)
                        else drawPath(Path().apply{moveTo(.2f*w,0f);lineTo(w,w*.5f);lineTo(.2f*w,w);close()},ink)
                    }
                }
                Pill("+10 秒"){act("forward")}
                Spacer(Modifier.weight(1f))
                Pill("${speed}×"){act("speed")}
                if(hdrOutput.isNotEmpty()){
                    Pill("HDR · $hdrOutput",hdrMenu){hdrMenu=!hdrMenu;more=false;act("tools")}
                }else Column(horizontalAlignment=Alignment.CenterHorizontally){
                    Pill(animeLabel,animeLabel=="超分 4K"){act("anime")}
                    if(viaVlc)Label("VLC 软解",Color(0xffffcc93),14)
                }
                Pill("更多",more){hdrMenu=false;more=!more;act("tools")}
            }
            if(hdrMenu && !playlist)dev.cxr.arc.HdrOptions(act)
            if(more && !playlist){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Pill(panLabel,!panLabel.startsWith("插帧")){act("pan")}
                    if(hasDm)Pill(if(dmOn)"弹幕开" else "弹幕关",dmOn){act("dm")}
                    Pill(if(subOn)"字幕开" else "字幕关",subOn){act("subToggle")}
                    Pill("选字幕"){act("subtitles")}
                    if(hasDm)Pill("更新弹幕"){act("dmSync")}
                    Spacer(Modifier.weight(1f))
                    Pill("退出影院"){act("exit")}
                }
            }
            if(playlist){
                Spacer(Modifier.height(10.dp))
                Label(titles[browse],mint)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment=Alignment.CenterVertically){
                    Pill("上一集"){browse=(browse-1).coerceAtLeast(0)}
                    Pill("播放第 ${browse+1} 项",true){select(browse)}
                    Pill("下一集"){browse=(browse+1).coerceAtMost(titles.lastIndex)}
                    Pill(if(autoplay)"连播开" else "连播关",autoplay){act("auto")}
                }
            }
        }
    }
}


@Composable fun LocalFolder(names:List<String>?,empty:Boolean,autoDm:Boolean,note:String,act:(String)->Unit,refresh:(Int)->Unit,play:(Int)->Unit) {
    var page by remember(names){mutableIntStateOf(0)}
    val count=names?.size?:0
    Column(Modifier.size(900.dp,346.dp).clip(RoundedCornerShape(36.dp))
        .background(Brush.verticalGradient(listOf(Color(0xfc222433),Color(0xfc0d101c))))
        .border(1.dp,Color(0x35ffffff),RoundedCornerShape(36.dp)).padding(22.dp,12.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Label("下载  /  番映",mint,25,Modifier.weight(1f))
            Pill(if(autoDm)"自动更新弹幕 ✓" else "自动更新弹幕",autoDm){act("dmAuto")}
            Pill("其他位置"){act("other")}
            Pill("居中"){act("center")}
            Pill(if(empty)"退出" else "返回播放"){act("return")}
        }
        Spacer(Modifier.height(6.dp))
        if(count==0)Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
            Label(if(names==null)"正在读取视频…" else "文件夹里暂无视频，可从其他位置选择",pale,23)
        }
        else {
            Column(Modifier.weight(1f)){
                names!!.drop(page*3).take(3).forEachIndexed{ offset,name ->
                    val title=name.substringBeforeLast(" · ").substringBeforeLast(".mkv").substringBeforeLast(".mp4")
                    val type=name.substringAfterLast(" · ","").substringBeforeLast(".").take(6)
                    Row(Modifier.fillMaxWidth().padding(vertical=3.dp).height(61.dp).clip(RoundedCornerShape(19.dp))
                        .background(Color(0x15ffffff)).clickable{play(page*3+offset)}.padding(horizontal=18.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Label("▶",mint,19)
                        Label(title,pale,20,Modifier.weight(1f).padding(horizontal=16.dp))
                        if(type=="原片")Pill("更新弹幕"){refresh(page*3+offset)}
                        else Label(if(type.startsWith("弹幕"))"已压入 · $type" else type,mint,17)
                    }
                }
            }
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Label(note.ifBlank{"共 $count 个视频"},Color(0xffacb6c9),18,Modifier.weight(1f))
            if(count>3){
                Pill("上一页"){page=(page-1).coerceAtLeast(0)}
                Label(" ${page+1} / ${(count+2)/3} ")
                Pill("下一页"){page=(page+1).coerceAtMost((count-1)/3)}
            }
        }
    }
}

@Composable internal fun MoveControls(act:(String)->Unit){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Label("移动银幕",mint,22)
        Label("推摇杆微调，或按住扳机、捏住银幕拖动",pale,17,Modifier.weight(1f).padding(start=16.dp))
        Pill("位置归零"){act("positionReset")}
        Pill("完成",true){act("move")}
    }
}

@Composable internal fun ScreenSettings(zoom:Int,distance:Int,tilt:Int,curve:Int,environment:Int,trim:Int,friend:Boolean?,act:(String)->Unit){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Label("银幕",mint,24)
        Label("拖动调大小和远近 · B / Y 移动银幕",pale,16,Modifier.weight(1f).padding(start=18.dp))
        Pill("恢复默认"){act("screenReset")}
        Pill("完成",true){act("settings")}
    }
    ScreenSlider("大小","$zoom%",zoom,45,15000,"缩小","放大","smaller","larger","zoom",act)
    ScreenSlider("距离","%.2f 米".format(distance/100f),distance,160,20000,"拉近","拉远","near","far","depth",act)
    ScreenSlider("俯仰","$tilt°",tilt,-45,60,"向下","向上","tiltDown","tiltUp","tilt",act)
    Row(verticalAlignment=Alignment.CenterVertically){
        Label("曲率  ")
        listOf("平面","轻弧","中弧","环绕").forEachIndexed{i,s->Pill(s,curve==i){act("curve$i")}}
        Pill(listOf("随片变光","固定灯光","纯黑")[environment]){act("light")}
    }
    Spacer(Modifier.height(2.dp))
    Row(verticalAlignment=Alignment.CenterVertically){
        Pill("移动银幕"){act("move")}
        Pill("左转 1°"){act("left")}
        Pill("${trim}° 归零"){act("level")}
        Pill("右转 1°"){act("right")}
        if(friend!=null)Pill(if(friend)"好友指示 · 开" else "好友指示 · 关",friend){act("friend")}
    }
}

@Composable internal fun AudioMenu(load:()->List<Sound>,act:(String)->Unit,viaVlc:Boolean,back:()->Unit){
    val ctx=androidx.compose.ui.platform.LocalContext.current
    val prefs=remember(ctx){ctx.getSharedPreferences("cinema",0)}
    var swap by remember{mutableStateOf(prefs.getBoolean("swapStereo",false))}
    val tracks=remember{runCatching(load).getOrDefault(emptyList())}
    var page by remember{mutableIntStateOf(0)}
    Row(verticalAlignment=Alignment.CenterVertically){
        Label("音轨  ·  仅本机生效",mint,20,Modifier.weight(1f))
        Pill(if(swap)"左右已互换" else "互换左右声道",swap){
            swap=!swap
            prefs.edit().putBoolean("swapStereo",swap).apply()
            act("tools")
        }
        if(page>0)Pill("上一页"){page--;act("tools")}
        if((page+1)*4<tracks.size)Pill("下一页"){page++;act("tools")}
        Pill("返回"){back();act("tools")}
    }
    if(!viaVlc&&swap)Label("重新打开影片后使用 VLC 互换声道",mint,16)
    if(tracks.isEmpty())Label("暂未读取到音轨，请在播放开始后重试")
    tracks.drop(page*4).take(4).forEachIndexed{i,t->
        Box(Modifier.fillMaxWidth().padding(vertical=3.dp).clip(RoundedCornerShape(16.dp))
            .background(if(t.active)mint else Color(0x20ffffff))
            .clickable{val ok=t.active||runCatching(t.choose).getOrDefault(false);back();act(if(ok)"audioChanged" else "audioFailed")}
            .padding(horizontal=20.dp,vertical=12.dp)){
            Label((if(t.active)"✓  " else "     ")+(page*4+i+1)+"    "+t.label,if(t.active)ink else pale,20)
        }
    }
}

@Composable internal fun HdrOptions(act:(String)->Unit){
    val ctx=androidx.compose.ui.platform.LocalContext.current
    var selected by remember{mutableStateOf(hdrPreference(ctx))}
    Row(verticalAlignment=Alignment.CenterVertically){
        HdrMode.entries.forEach{mode->
            Pill(mode.label,selected==mode){
                selected=mode
                ctx.getSharedPreferences("cinema",0).edit().putString("hdrMode",mode.name).apply()
                act("tools")
            }
        }
        Label("下次打开影片生效 · 仅本机",mint,16,Modifier.padding(start=10.dp))
    }
}
