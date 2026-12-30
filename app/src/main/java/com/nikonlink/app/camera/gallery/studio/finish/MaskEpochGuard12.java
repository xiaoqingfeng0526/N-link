package com.nikonlink.app.camera.gallery.studio.finish;

import java.util.BitSet;
import java.util.function.Supplier;

/** Per-model runtime version for app-owned selection weights. No filesystem work under this monitor. */
public final class MaskEpochGuard12 {
    private final long[] revision;
    public MaskEpochGuard12(int slots) {
        if (slots < 1) throw new IllegalArgumentException("slots");
        revision = new long[slots];
    }
    public static final class Changed extends IllegalStateException {
        public final int slot;
        Changed(int slot) {
            super("Selected AI mask model changed while processing this photo; the original was kept.");
            this.slot = slot;
        }
    }
    public final class Lease {
        private final int[] slots;
        private final long[] epochs;
        private Lease(int[] slots,long[] epochs) { this.slots=slots;this.epochs=epochs; }
        private void checkLocked() {
            for(int i=0;i<slots.length;i++) if(revision[slots[i]]!=epochs[i]) throw new Changed(slots[i]);
        }
        public void check() { synchronized(MaskEpochGuard12.this) { checkLocked(); } }
        /** Use only for a bounded terminal visibility update; never for model IO or inference. */
        public <T> T committing(Supplier<T> atomicVisibilityUpdate) {
            synchronized(MaskEpochGuard12.this) { checkLocked();return atomicVisibilityUpdate.get(); }
        }
    }
    public synchronized Lease lease(int... usedSlots) {
        BitSet s=new BitSet(revision.length);
        for(int i: usedSlots){if(i<0||i>=revision.length)throw new IndexOutOfBoundsException(Integer.toString(i));s.set(i);}
        int[] keys=s.stream().toArray();
        long[] stamps=new long[keys.length];
        for(int i=0;i<keys.length;i++){
            long stamp=revision[keys[i]];
            if((stamp&1)!=0) throw new Changed(keys[i]);
            stamps[i]=stamp;
        }
        return new Lease(keys,stamps);
    }
    public void changing(int slot,Runnable switchVerifiedModel) {
        synchronized(this) {
            if(slot<0||slot>=revision.length)throw new IndexOutOfBoundsException(Integer.toString(slot));
            if((revision[slot]&1)!=0)throw new Changed(slot);
            revision[slot]++;
        }
        // The odd epoch makes readers fail immediately; rename/prefs/IO do not block a monitor waiter.
        try { switchVerifiedModel.run(); }
        finally { synchronized(this) { revision[slot]++; } }
    }
}
