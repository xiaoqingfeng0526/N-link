package org.nlink.portrait;

/** This size/time accounting follows the real run, never a returned bitmap. */
public interface PortraitMetrics12 {
    void add(String name, long value);
    void time(String name, long ns);
    // Explicit lab-only test hooks. Normal editor/export never activate these methods.
    default boolean textured512Shadow() { return false; }
    /** V1 compatibility only. Strings, including successful-looking old ones, are never admitted. */
    @Deprecated default String textured512PriorWitness() { return ""; }
    default String textured512Scope() { return ""; }
    /** Hash of the exact read-only original bound by the pending RAW/ticket owner. Empty rejects. */
    default String textured512ReadOnlySource() { return ""; }
    /** Query the live signed model store generation, not a cached UI setting. Negative rejects. */
    default long textured512CurrentModelGeneration() { return -1L; }
    default Textured512Probe12.ApprovedProof textured512ReplayProof() { return null; }
    /** approved is null for every failed check. No reusable raw witness is returned. */
    default void textured512Result(Textured512Probe12.ApprovedProof approved,String alpha,int[] geometry,
                                  long expected,long checked,long inputDiff,long floatDiff,long q7Diff) {}
}
