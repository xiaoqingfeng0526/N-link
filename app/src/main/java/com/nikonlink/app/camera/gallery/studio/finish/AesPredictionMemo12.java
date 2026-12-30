package com.nikonlink.app.camera.gallery.studio.finish;

import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.Supplier;

/** Process-local Aes coefficient memo. Its guard is the owner's source/epoch/cancel fence. */
public final class AesPredictionMemo12<K,V> {
    private final LinkedHashMap<K,V> values = new LinkedHashMap<>(8,.75f,true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<K,V> e) { return size() > 8; }
    };

    // Publishing a snapshot of at most eight references avoids waiting behind
    // a different photo's synchronized inference. Never perform an access-order
    // get on the mutable live map outside the lock.
    private volatile java.util.Map<K,V> ready139=java.util.Collections.emptyMap();
    public V cached139(K key) { return ready139.get(key); }

    public synchronized V obtain(K key, Runnable guard, Supplier<V> predictor, Runnable onHit) {
        guard.run(); // caller may have waited behind another photo while its model generation changed
        V previous = values.get(key);
        if (previous != null) {
            guard.run(); // in particular do not deliver a warmed entry after cancellation or deletion
            onHit.run();
            return previous;
        }
        V value = Objects.requireNonNull(predictor.get());
        guard.run(); // a canceled or stale result cannot populate the cache
        values.put(key,value);
        ready139=new LinkedHashMap<>(values);
        return value;
    }
}
