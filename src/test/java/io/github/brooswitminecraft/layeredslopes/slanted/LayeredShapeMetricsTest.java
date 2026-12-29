package io.github.brooswitminecraft.layeredslopes.slanted;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LayeredShapeMetricsTest {
    public static final class Api {
        static final Map<String,String> schema=new LinkedHashMap<>();
        static final Map<String,Double> values=new LinkedHashMap<>();
        static boolean active,fail;
        static int checks;
        public static boolean registerHistogram(String name,String unit){schema.put(name,unit);return true;}
        public static boolean enabled(){checks++;return active;}
        public static void record(String name,double value){if(fail)throw new IllegalStateException();values.put(name,value);}
        static void reset(){schema.clear();values.clear();active=false;fail=false;checks=0;}
    }
    @Test void optInIndependentStreamsReportRealAllocationDelta() {
        Api.reset();
        var bytes=new AtomicLong(100);
        var m=LayeredShapeMetrics.bind(Api.class,bytes::get);
        assertEquals(6,Api.schema.size());
        assertEquals("By",Api.schema.get(LayeredShapeMetrics.COLD_BYTES));
        for(int i=0;i<LayeredShapeMetrics.COLD_EVERY;i++)assertNull(m.beginCold());
        assertTrue(Api.values.isEmpty());
        Api.active=true;
        for(int i=1;i<LayeredShapeMetrics.COLD_EVERY;i++)assertNull(m.beginCold());
        var start=m.beginCold();assertNotNull(start);bytes.addAndGet(2345);
        m.finishCold(start,4,123);
        assertEquals(2345.0,Api.values.get(LayeredShapeMetrics.COLD_BYTES));
        assertEquals(4.0,Api.values.get(LayeredShapeMetrics.GRID));
        assertEquals(123.0,Api.values.get(LayeredShapeMetrics.CACHE_SIZE));
        assertTrue(Api.values.get(LayeredShapeMetrics.COLD_MS)>=0);
        for(int i=1;i<LayeredShapeMetrics.CORNER_EVERY;i++)assertNull(m.beginCorner());
        start=m.beginCorner();assertNotNull(start);bytes.addAndGet(345);
        m.finishCorner(start);
        assertEquals(345.0,Api.values.get(LayeredShapeMetrics.CORNER_BYTES));
        assertTrue(Api.values.get(LayeredShapeMetrics.CORNER_MS)>=0);
        assertEquals(3,Api.checks);
    }
    @Test void allocationReadInitializationAndFinishAreOutsideElapsedTime() {
        var time=new AtomicLong();
        var bytes=new AtomicLong();
        var recorded=new LinkedHashMap<String,Double>();
        LayeredShapeMetrics.Port port=new LayeredShapeMetrics.Port() {
            public boolean enabled(){return true;}
            public void record(String name,double value){recorded.put(name,value);}
        };
        // Simulate 50ms overhead per allocation-counter read, without sleeping.
        var m=new LayeredShapeMetrics(port,()->{
            time.addAndGet(50_000_000L);
            return bytes.get();
        },time::get);
        for(int i=1;i<LayeredShapeMetrics.COLD_EVERY;i++)assertNull(m.beginCold());
        var start=m.beginCold();assertNotNull(start);
        time.addAndGet(2_000_000L);bytes.addAndGet(100);
        m.finishCold(start,3,10);
        assertEquals(2.0,recorded.get(LayeredShapeMetrics.COLD_MS));
        assertEquals(100.0,recorded.get(LayeredShapeMetrics.COLD_BYTES));
        for(int i=1;i<LayeredShapeMetrics.CORNER_EVERY;i++)assertNull(m.beginCorner());
        start=m.beginCorner();assertNotNull(start);
        time.addAndGet(3_000_000L);bytes.addAndGet(200);
        m.finishCorner(start);
        assertEquals(3.0,recorded.get(LayeredShapeMetrics.CORNER_MS));
        assertEquals(200.0,recorded.get(LayeredShapeMetrics.CORNER_BYTES));
    }

    @Test void allocationUnavailableDoesNotInventZeroOrDisableTimeMetrics() {
        Api.reset();Api.active=true;
        var m=LayeredShapeMetrics.bind(Api.class,()->-1);
        for(int i=1;i<LayeredShapeMetrics.COLD_EVERY;i++)assertNull(m.beginCold());
        var start=m.beginCold();assertNotNull(start);
        m.finishCold(start,0,8);
        assertFalse(Api.values.containsKey(LayeredShapeMetrics.COLD_BYTES));
        assertTrue(Api.values.get(LayeredShapeMetrics.COLD_MS)>=0);
        assertEquals(0.0,Api.values.get(LayeredShapeMetrics.GRID));
    }
    @Test void missingOrFailingObserverNeverAffectsShapeLookup(){
        var absent=LayeredShapeMetrics.bind(Object.class,()->{throw new AssertionError("allocation reader called without observer");});
        for(int i=0;i<600;i++)assertNull(absent.beginCorner());
        Api.reset();Api.active=true;
        var m=LayeredShapeMetrics.bind(Api.class,()->1);
        for(int i=1;i<LayeredShapeMetrics.COLD_EVERY;i++)assertNull(m.beginCold());
        var start=m.beginCold();assertNotNull(start);
        Api.fail=true;
        assertDoesNotThrow(()->m.finishCold(start,3,12));
        for(int i=0;i<600;i++)assertNull(m.beginCorner());
        assertEquals(1,Api.checks);
    }
}
