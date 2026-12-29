package io.github.brooswitminecraft.layeredslopes.slanted;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.Direction;
import io.github.brooswitminecraft.layeredslopes.Anchor;

/** Real Minecraft shape equivalence and diagnostic allocation comparison. */
class ExactRowCoalescingTest {
    record Input(Anchor anchor, CornerHeights.ResolvedCorners corners, double own, int grid) {}
    private static VoxelShape box(Input a, double x0, double z0, double x1, double z1, double h) {
        return a.anchor().isCeiling() ? Block.box(x0,16-h,z0,x1,16,z1) : Block.box(x0,0,z0,x1,h,z1);
    }
    // Exact pre-optimization row-box reference: unchanged sampling, X run math, and union.
    static List<VoxelShape> originalBoxes(Input a) {
        var c=a.corners();
        if (SlantedRampShapes.spread(c,a.own())==0) return List.of(box(a,0,0,16,16,a.own()));
        int grid=a.grid(); double size=16.0/grid;
        List<VoxelShape> boxes=new ArrayList<>(grid);
        for(int z=0;z<grid;z++) {
            double minZ=z*size, centerZ=(minZ+size/2)/16;
            double[] heights=new double[grid];
            for(int x=0;x<grid;x++) heights[x]=Math.clamp(SlantedLayeredGeometry.heightAt(
                (x*size+size/2)/16,centerZ,c.nw(),c.ne(),c.sw(),c.se(),a.own()),0.0,16.0);
            for(int x=0;x<grid;) {
                int end=x+1;double low=heights[x],high=heights[x];
                while(end<grid) {
                    double lo=Math.min(low,heights[end]),hi=Math.max(high,heights[end]);
                    if(hi-lo>0.0)break;
                    low=lo;high=hi;end++;
                }
                boxes.add(box(a,x*size,minZ,end*size,minZ+size,heights[end-1]));x=end;
            }
        }
        return boxes;
    }
    static VoxelShape original(Input a) {
        return SlantedRampShapes.unionBalanced(originalBoxes(a)).shape().optimize();
    }
    static VoxelShape candidate(Input a) {
        return SlantedRampShapes.buildWithGrid(a.anchor(),a.corners(),a.own(),a.grid(),0.0);
    }
    static List<Input> inputs(int count, boolean aligned) {
        Random random=new Random(8023);
        List<Input> cases=new ArrayList<>();
        for(int i=0;i<count;i++) {
            double nw=random.nextInt(17),ne=random.nextInt(17);
            double sw=aligned?nw:random.nextInt(17), se=aligned?ne:random.nextInt(17);
            double own=aligned?(nw+ne)/2:random.nextInt(17);
            int grid=new int[]{2,3,4,8,16}[i%5];
            cases.add(new Input(i%2==0?Anchor.FLOOR:Anchor.CEILING,new CornerHeights.ResolvedCorners(nw,ne,sw,se),own,grid));
        }
        return cases;
    }
    @Test void exactOccupiedGeometryAndCollision() {
        int baseline=0, revised=0;
        var cases=new ArrayList<>(inputs(250,false));cases.addAll(inputs(250,true));
        for(Input a:cases) {
            VoxelShape before=original(a),actual=candidate(a);
            int originalCount=originalBoxes(a).size();
            int revisedCount=SlantedRampShapes.exactRowBoxes(a.anchor(),a.corners(),a.own(),a.grid()).size();
            assertFalse(Shapes.joinIsNotEmpty(before,actual,BooleanOp.NOT_SAME),a.toString());
            assertTrue(revisedCount<=originalCount,a.toString());
            baseline+=originalCount;revised+=revisedCount;
            for(Direction.Axis axis:Direction.Axis.values()) {
                for(AABB mover:List.of(new AABB(-.3,.1,.2,-.1,.4,.4),new AABB(.2,1.1,.2,.4,1.3,.4),
                    new AABB(.2,.1,1.1,.4,.4,1.3))) {
                    for(double delta:new double[]{-.7,.7})
                        assertEquals(before.collide(axis,mover,delta),actual.collide(axis,mover,delta),1e-9,a.toString());
                }
            }
        }
        assertTrue(revised<baseline);
        System.out.printf("EXACT_SHAPE_CASES=%d BOXES=%d -> %d%n",cases.size(),baseline,revised);
    }
    static volatile Object sink;
    static long[] measure(List<Input> cases, boolean candidate) {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        long thread=Thread.currentThread().threadId();
        long bytes=bean.getThreadAllocatedBytes(thread),start=System.nanoTime();
        for(Input a:cases) sink=candidate?candidate(a):original(a);
        return new long[]{System.nanoTime()-start,bean.getThreadAllocatedBytes(thread)-bytes};
    }
    @Test void exploratoryAllocationAndTime() {
        org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.getBoolean("layered.testAllocation"), "opt-in diagnostic benchmark");
        for(boolean aligned:new boolean[]{false,true}) {
            List<Input> cases=inputs(120,aligned);
            measure(cases,false);measure(cases,true);
            long[] a=measure(cases,false),b=measure(cases,true),c=measure(cases,false);
            System.out.printf("ROW_COALESCE aligned=%s n=%d elapsed_ms=%.2f/%.2f/%.2f allocated=%d/%d/%d%n",
                aligned,cases.size(),a[0]/1e6,b[0]/1e6,c[0]/1e6,a[1],b[1],c[1]);
        }
    }
}
