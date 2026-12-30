package org.nlink.portrait;

/** Limit cached graphs only. Each inference remains serialized. */
final class HtpCapacity24 {
    private HtpCapacity24() {}
    // Only a dedicated CPU worker may use this budget; ordinary ORT sessions stay at two.
    static int workerThreads36(int slots,int cores,boolean optOut) {
        return !optOut && slots==2 && cores>=6 ? 4 : 2;
    }
    static int limit(boolean low,long available,long threshold,boolean single) {
        if(low || threshold<0 || available<=threshold)return 0;
        long budget=available-threshold;
        if(budget<=(1L<<30))return 0;
        return !single && budget>(2L<<30)?2:1;
    }
}
