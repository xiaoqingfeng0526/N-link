package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class ColorReuse242Test {
    private val edit=DevelopColor().with(MixerColor.RED,DevelopHsl(12f))
    @Test fun handoffExpiresAndDoesNotKeepThePreviousTicketAlive(){
        val pool=ColorReuse242.Cache()
        val a=pool.take(edit,1)!!
        assertFalse(a.warm)
        val id=pool.put(a,2)
        val b=pool.take(edit.copy(),5)!!
        assertTrue(b.warm)
        assertSame(a.tables,b.tables)
        assertNotSame(a.lanes,b.lanes)
        assertFalse(pool.take(edit,6)!!.warm)
        pool.put(b,7)
        pool.expire(id)
        val c=pool.take(edit,8)!!
        assertTrue(c.warm)
        pool.put(c,10)
        assertFalse(pool.take(edit,8010)!!.warm)
    }
    @Test fun mutableInputsAndDifferentTransformsCannotBorrow(){
        val pool=ColorReuse242.Cache()
        val list=edit.mixer.toMutableList()
        val request=edit.copy(mixer=list)
        val a=pool.take(request,1)!!
        list[0]=DevelopHsl(14f)
        assertEquals(edit,a.edit)
        pool.put(a,2)
        val b=pool.take(request,3)!!
        assertFalse(b.warm)
        assertNotSame(a.tables,b.tables)
        pool.put(b,4)
        assertNull(pool.take(request.copy(monochrome=true),5))
        assertNull(pool.take(DevelopColor(),6))
        assertFalse(pool.take(request,7)!!.warm)
    }
    @Test fun firstTouchCountsOnlyExactPreviousKeys(){
        val q=ColorReuse242.Counts()
        q.record(0,true);q.record(0,true);q.record(63,false);q.record(63,true)
        q.record(64,true);q.record(262143,true)
        assertEquals(3L,q.inherited)
        assertEquals(5L,q.hits)
        assertEquals(1L,q.misses)
    }
    @Test fun singleGenerationTimerDropsInactiveLease(){
        val p=ColorReuse242.Cache()
        val a=p.take(edit,0)!!
        val id=p.put(a,5)
        p.expire(id)
        assertFalse(p.take(edit,6)!!.warm)
    }
}
