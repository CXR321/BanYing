package dev.cxr.arc

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.pico.spatial.ui.foundation.dsl.*
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import dev.cxr.byp.banying.LibraryWindow

private const val LibraryId="FilmLibrary"
private var owner by mutableStateOf<LibraryWindow?>(null)

internal fun SpatialAppScope.libraryContainer(){
    WindowContainer(id=LibraryId, form=Form.Planar,
        defaultSize=WindowContainerSize(1.4f,.952f,0f,LengthUnit.Meters),
        placement={containers.firstOrNull()?.let{anchor->Placement.left(anchor)}?:Placement.none()}
    ){
        val side=owner
        if(side!=null)key(side){
            DisposableEffect(side){
                side.mover.window=true
                android.util.Log.i("FilmWindow","system window attached")
                onDispose{
                    side.mover.window=false
                    if(owner===side)side.foldLibrary()
                }
            }
            AndroidView(factory={ctx->android.widget.FrameLayout(ctx)},modifier=Modifier.fillMaxSize(),update={frame->
                if(side.web.parent!==frame){
                    (side.web.parent as? android.view.ViewGroup)?.removeView(side.web)
                    frame.addView(side.web)
                }
            },onRelease={it.removeAllViews()})
        }
    }
}
@Composable internal fun ManageLibrary(side:LibraryWindow,open:Boolean){
    val nav=LocalSpatialNavigator.current
    DisposableEffect(side,open,nav){
        if(open){
            owner=side
            runCatching{nav.openWindowContainer(LibraryId)}.onFailure{android.util.Log.w("FilmWindow","fallback",it)}
        }
        onDispose{
            if(owner===side){
                owner=null
                runCatching{nav.closeWindowContainer(LibraryId)}
                side.mover.window=false
            }
        }
    }
}
