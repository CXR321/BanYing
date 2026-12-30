package dev.cxr.arc

import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.*

// The hall follows the initial head pitch. Turning left about its tilted Y
// axis alone lowers the library as the viewer reclines. Undo that pitch,
// turn about gravity, then elevate the panel to the screen's sight line.
internal data class LibraryAngles(val undo:Float,val elevation:Float)

internal fun libraryAngles(head:Float,screen:Float):LibraryAngles {
    val deg=PI.toFloat()/180f
    // Near the zenith use the viewer's local left to avoid covering the film.
    val weight=((65f*deg-abs(head))/(30f*deg)).coerceIn(0f,1f)
    val pitch=head*weight
    val adjustment=(screen-head).coerceIn(-25f*deg,25f*deg)
    return LibraryAngles(-pitch,(pitch+adjustment).coerceIn(-48f*deg,48f*deg))
}

internal fun libraryRotation(head:Float,offset:Float,tilt:Int,shiftY:Float,mover:LibraryMover):Quat{
    val radians=PI.toFloat()/180f
    val angles=libraryAngles(head,head+(offset*6.2f+tilt)*radians+atan(shiftY))
    fun pitch(a:Float)=Quat(sin(a/2),0f,0f,cos(a/2))
    mover.automaticPitch=angles.elevation
    val yaw=mover.location.yaw/2
    return pitch(angles.undo)*Quat(0f,sin(yaw),0f,cos(yaw))*pitch(mover.location.pitch?:angles.elevation)
}

// Lower the attachment by half the 40 dp grip so the library stays centred.
internal fun libraryPosition(rotation:Quat,radius:Float)=rotation.rotateVector(Vector3(0f,-1.40f*20/1000,-radius))
