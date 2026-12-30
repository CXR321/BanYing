package dev.cxr.duo
import org.junit.Assert.*
import org.junit.Test

class SharedShelfTest {
    @Test fun sortingPrecedesPaginationAndDoesNotChangeEpisodeIds(){
        val shelf=SharedShelf()
        shelf.replace((0..20).map{SharedShelf.Series("Title $it",listOf(SharedShelf.Episode("one","$it","uri")),it.toLong(),it%2==0)})
        val view=shelf.current
        val ordered=(0..1).flatMap{view.page(-1,it,"",true,true).rows}.map{it.index}
        assertEquals((19 downTo 1 step 2).toList()+(20 downTo 0 step 2).toList(),ordered)
        assertEquals("19",view.episode(view.revision,ordered.first(),0)?.id)
        assertEquals(1,view.page(-1,0,"Title 1",false,true).rows.first().index)
        assertEquals(20,view.page(-1,0,"",true,false).rows.first().index)
        assertEquals(0,view.page(-1,0,"").rows.first().index)
    }
    @Test fun searchAndPagingKeepOriginalIndex(){
        val shelf=SharedShelf()
        val eps=(0..20).map{SharedShelf.Episode("Episode $it","private-$it","uri-$it")}
        shelf.replace((0..30).map{SharedShelf.Series("Show $it",eps)})
        val view=shelf.current
        assertEquals(16,view.page(-1,1,"").rows.first().index)
        assertEquals(20,view.page(-1,0,"SHOW 20").rows.single().index)
        assertEquals(5,view.page(20,1,"").rows.size)
        assertEquals("uri-18",view.episode(view.revision,20,18)?.uri)
        assertNull(view.episode(view.revision,20,-1))
        assertFalse(view.page(20,0,"").toString().contains("private"))
        shelf.replace(emptyList())
        assertNull(shelf.current.episode(view.revision,20,18))
        shelf.replace(view.series)
        assertNull(shelf.current.episode(view.revision,20,18))
    }
}
