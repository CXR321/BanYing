package dev.cxr.duo
import org.junit.Assert.*
import org.junit.Test
class AudioPaceTest{
 @Test fun jitter(){
  val p=AudioPace()
  for(i in 0..100){
   val t=5000L+i*80
   assertEquals(1f,p.update(t,t-i%3*80,if(i%2==0)210 else -170),0f)
  }
 }
 @Test fun sustained(){
  val p=AudioPace()
  for(i in 0..6){val t=5000L+i*240;p.update(t,t,230)}
  assertEquals(1.02f,p.update(6680,6680,90),0f)
  p.update(7000,7000,10)
  p.update(7240,7240,10);p.update(7480,7480,10)
  assertEquals(1f,p.update(7720,7720,10),0f)
  for(i in 0..6){val t=8100L+i*240;p.update(t,t,-230)}
  assertEquals(1f,p.update(9600,9600,-230),0f)
  assertEquals(.98f,p.update(9850,9850,-230),0f)
  assertEquals(1f,p.update(11000,9850,-100),0f)
 }
 @Test fun briefBuffer(){
  val gate=BufferGate()
  gate.signal(true,10);gate.signal(true,80)
  assertFalse(gate.stalled(150));assertTrue(gate.stalled(190))
  gate.signal(false,200);assertFalse(gate.stalled(201))
 }
}
