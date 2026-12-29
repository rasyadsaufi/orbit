package com.squid.orbit.feature.gym.ui.home

import org.junit.Assert.*
import org.junit.Test

class NightfallTest {
    @Test fun gateUsesDailyActivityWithoutOverkill() {
        assertEquals(100, gateHealth(0, false))
        assertEquals(75, gateHealth(0, true))
        assertEquals(75, gateHealth(1, false))
        assertEquals(25, gateHealth(3, false))
        assertEquals(0, gateHealth(3, true))
        assertEquals(0, gateHealth(4, false))
        assertEquals(0, gateHealth(50, true))
    }
    @Test fun dailyLimits(){
        assertEquals(0,dailyXp(0,false))
        assertEquals(20,dailyXp(0,true))
        assertEquals(60,dailyXp(1,false))
        assertEquals(80,dailyXp(2,true))
        assertEquals(100,dailyXp(3,true))
        assertEquals(100,dailyXp(100,true))
    }
    @Test fun kilometerSplits(){
        val r=Track(1,5,true).add(0.0,0.0,null,0.0,true)
            .copy(moving=750.0).add(0.0,.02,null,2500.0,false)
        assertEquals(listOf(1000.0 to 300.0,1000.0 to 300.0,500.0 to 150.0),r.splits())
        assertEquals("5:00",pace(r.moving,r.meters))
        assertEquals("–:––",pace(0.0,0.0))
    }
    @Test fun resumeNeverBridges(){
        val r=Track(1,5,false).add(0.0,0.0,1.0,0.0,true)
            .add(0.0,.001,4.0,110.0,false).add(0.0,.02,200.0,1900.0,true)
        assertEquals(110.0,r.meters,0.01)
        assertEquals(3.0,r.gain,0.01)
    }
}