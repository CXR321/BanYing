package dev.cxr.duo
import org.junit.Assert.*
import org.junit.Test

class RoomProgressTest {
    @Test fun onlyOwnFilm(){
        val rows=mutableListOf<Triple<String,Int,Int>>()
        val p=RoomProgress{id,sec,total->rows.add(Triple(id,sec,total))}
        p.select(null)
        p.sample(50000,60000,true,10000)
        p.select("own")
        p.sample(45000,60000,false,11000)
        assertTrue(rows.isEmpty())
        p.sample(45000,60000,true,12000)
        p.sample(46000,60000,true,13000)
        assertEquals(1,rows.size)
        p.sample(47000,60000,false,14000)
        p.sample(48000,60000,true,15000,flush=true)
        p.select(null)
        p.sample(59000,60000,true,22000,ended=true)
        assertEquals(listOf(45,47,48),rows.map{it.second})
        assertTrue(rows.all{it.first=="own"})
    }
    @Test fun endBeforeReset(){
        val rows=mutableListOf<Int>()
        val p=RoomProgress{_,sec,_->rows.add(sec)}
        p.select("local")
        p.sample(55000,60001,true,11000)
        p.sample(60001,60001,false,16000,ended=true)
        p.sample(1000,60001,false,17000,flush=true)
        assertEquals(listOf(55,61),rows)
    }
}
