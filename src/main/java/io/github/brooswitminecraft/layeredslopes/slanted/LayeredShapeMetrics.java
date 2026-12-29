package io.github.brooswitminecraft.layeredslopes.slanted;

import com.sun.management.ThreadMXBean;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.management.ManagementFactory;
import java.util.function.LongSupplier;

/** Optional sampled geometry measurements. Never changes collision, shape keys or neighbor access. */
final class LayeredShapeMetrics {
    static final String COLD_MS = "layeredblocks.shape.cold_build_ms";
    static final String COLD_BYTES = "layeredblocks.shape.cold_allocated";
    static final String GRID = "layeredblocks.shape.actual_grid";
    static final String CACHE_SIZE = "layeredblocks.shape.cache_size";
    static final String CORNER_MS = "layeredblocks.shape.corner_sample_ms";
    static final String CORNER_BYTES = "layeredblocks.shape.corner_allocated";
    static final int COLD_EVERY = 64;
    static final int CORNER_EVERY = 256;
    private static final String API = "io.github.brooswitminecraft.observability.ObservabilityApi";

    interface Port {
        boolean enabled();
        void record(String name,double value);
    }

    interface Allocations { long allocated(); }

    private static final class Counter {
        int cold,corner;
    }
    record Sample(long start,long bytes) {}
    private static final class Holder {
        static final LayeredShapeMetrics INSTANCE = discover();
    }
    static LayeredShapeMetrics instance() { return Holder.INSTANCE; }
    private static final class Memory {
        static final ThreadMXBean BEAN = discover();
        private static ThreadMXBean discover() {
            try { return ManagementFactory.getPlatformMXBean(ThreadMXBean.class); }
            catch (RuntimeException | LinkageError unavailable) { return null; }
        }
        static long allocated() {
            try {
                return BEAN != null && BEAN.isThreadAllocatedMemorySupported() && BEAN.isThreadAllocatedMemoryEnabled()
                    ? BEAN.getCurrentThreadAllocatedBytes() : -1;
            } catch(RuntimeException | LinkageError unavailable) { return -1; }
        }
    }

    private volatile Port port;
    private final Allocations allocations;
    private final LongSupplier clock;
    private final ThreadLocal<Counter> counters=ThreadLocal.withInitial(Counter::new);
    LayeredShapeMetrics(Port port,Allocations allocations) { this(port,allocations,System::nanoTime); }
    LayeredShapeMetrics(Port port,Allocations allocations,LongSupplier clock) {
        this.port=port;this.allocations=allocations;this.clock=clock;
    }

    private static LayeredShapeMetrics discover() {
        try { return bind(Class.forName(API,false,LayeredShapeMetrics.class.getClassLoader()),Memory::allocated); }
        catch (ClassNotFoundException | LinkageError | SecurityException unavailable) { return new LayeredShapeMetrics(null,Memory::allocated); }
    }

    static LayeredShapeMetrics bind(Class<?> api,Allocations allocations) {
        try {
            var lookup=MethodHandles.publicLookup();
            var register=lookup.findStatic(api,"registerHistogram",MethodType.methodType(boolean.class,String.class,String.class));
            var enabled=lookup.findStatic(api,"enabled",MethodType.methodType(boolean.class));
            var record=lookup.findStatic(api,"record",MethodType.methodType(void.class,String.class,double.class));
            if (!(boolean) register.invokeExact(COLD_MS,"ms")
                || !(boolean) register.invokeExact(COLD_BYTES,"By")
                || !(boolean) register.invokeExact(GRID,"1")
                || !(boolean) register.invokeExact(CACHE_SIZE,"1")
                || !(boolean) register.invokeExact(CORNER_MS,"ms")
                || !(boolean) register.invokeExact(CORNER_BYTES,"By")) return new LayeredShapeMetrics(null,allocations);
            return new LayeredShapeMetrics(new ReflectivePort(enabled,record),allocations);
        } catch(Throwable incompatible) {
            rethrowFatal(incompatible);
            return new LayeredShapeMetrics(null,allocations);
        }
    }

    Sample beginCold() { return port != null && (++counters.get().cold & (COLD_EVERY-1)) == 0 ? begin() : null; }
    Sample beginCorner() { return port != null && (++counters.get().corner & (CORNER_EVERY-1)) == 0 ? begin() : null; }
    private Sample begin() {
        Port current=port;
        if(current==null)return null;
        try {
            if (!current.enabled()) return null;
            // The first allocation read can initialize the management bean; never
            // attribute instrumentation initialization or the ending read to geometry.
            long bytes=allocated();
            return new Sample(clock.getAsLong(),bytes);
        }
        catch(RuntimeException | LinkageError unavailable) { port=null;return null; }
    }

    private long allocated() {
        try { return allocations.allocated(); }
        catch(RuntimeException | LinkageError unavailable) { return -1; }
    }

    void finishCold(Sample sample,int grid,long size) {
        Port current=port;
        if(sample==null||current==null)return;
        double elapsed=(clock.getAsLong()-sample.start())/1_000_000.0;
        long bytes=allocated();
        try {
            current.record(COLD_MS,elapsed);
            if(sample.bytes()>=0 && bytes>=sample.bytes())current.record(COLD_BYTES,bytes-sample.bytes());
            current.record(GRID,grid);
            current.record(CACHE_SIZE,size);
        } catch(RuntimeException | LinkageError unavailable) { port=null; }
    }

    void finishCorner(Sample sample) {
        Port current=port;
        if(sample==null||current==null)return;
        double elapsed=(clock.getAsLong()-sample.start())/1_000_000.0;
        long bytes=allocated();
        try {
            current.record(CORNER_MS,elapsed);
            if(sample.bytes()>=0 && bytes>=sample.bytes())current.record(CORNER_BYTES,bytes-sample.bytes());
        } catch(RuntimeException | LinkageError unavailable) { port=null; }
    }

    private record ReflectivePort(MethodHandle enabledHandle,MethodHandle recordHandle) implements Port {
        public boolean enabled() {
            try { return (boolean) enabledHandle.invokeExact(); }
            catch(Throwable failure){rethrowFatal(failure);throw new IllegalStateException("Optional metrics unavailable");}
        }
        public void record(String key,double value) {
            try { recordHandle.invokeExact(key,value); }
            catch(Throwable failure){rethrowFatal(failure);throw new IllegalStateException("Optional metrics unavailable");}
        }
    }
    private static void rethrowFatal(Throwable failure) {
        if(failure instanceof VirtualMachineError fatal)throw fatal;
        if(failure instanceof ThreadDeath fatal)throw fatal;
    }
}
