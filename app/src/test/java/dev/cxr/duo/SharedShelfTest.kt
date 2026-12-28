package dev.cxr.duo
import org.junit.Assert.*
import org.junit.Test

class SharedShelfTest {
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
