// Copyright 2014 The Go Authors. All rights reserved.
// Use of this source code is governed by a BSD-style license.
//
// Custom version: loads "gocore" in the :firefox process and "gojni" elsewhere,
// so both V2Ray and Firefox Go runtimes can coexist in the same APK.

package go;

import android.app.Application;
import android.os.Process;
import android.util.Log;
import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.ref.PhantomReference;
import java.lang.ref.ReferenceQueue;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.logging.Logger;

public class Seq {
    private static Logger log = Logger.getLogger("GoSeq");

    private static final int NULL_REFNUM = 41;
    public static final Ref nullRef = new Ref(NULL_REFNUM, null);

    private static final GoRefQueue goRefQueue = new GoRefQueue();
    static final RefTracker tracker;

    static {
        // Choose native library based on process name
        String lib = "gojni"; // default for main process (V2Ray)
        try {
            String proc = getProcessName();
            if (proc != null && proc.endsWith(":firefox")) {
                lib = "gocore";
            }
        } catch (Exception e) {
            Log.w("GoSeq", "Could not determine process name, defaulting to gojni");
        }
        System.loadLibrary(lib);
        init();
        Universe.touch();
        tracker = new RefTracker();
    }

    /** Determine the current process name. */
    private static String getProcessName() {
        // API 28+
        try {
            return Application.getProcessName();
        } catch (Throwable ignored) {}
        // Fallback: read /proc/self/cmdline
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/cmdline"))) {
            String name = r.readLine();
            if (name != null) return name.trim().replace("\0", "");
        } catch (Exception ignored) {}
        return null;
    }

    public static void setContext(android.content.Context ctx) {
        setContext((Object) ctx);
    }

    private static native void init();

    public static void touch() {}

    private Seq() {}

    static native void setContext(Object ctx);

    public static void incRefnum(int refnum) {
        tracker.incRefnum(refnum);
    }

    public static int incRef(Object o) {
        return tracker.inc(o);
    }

    public static int incGoObjectRef(GoObject o) {
        return o.incRefnum();
    }

    public static void trackGoRef(int refnum, GoObject obj) {
        if (refnum > 0) {
            throw new RuntimeException("trackGoRef called with Java refnum" + refnum);
        }
        goRefQueue.track(refnum, obj);
    }

    public static Ref getRef(int refnum) {
        return tracker.get(refnum);
    }

    public static native void incGoRef(int refnum, GoObject obj);

    static native void destroyRef(int refnum);

    static void decRef(int refnum) {
        tracker.dec(refnum);
    }

    // ---- Inner types ----

    public interface GoObject {
        int incRefnum();
    }

    public interface Proxy extends GoObject {}

    public static final class Ref {
        public final int refnum;
        private int refcnt;
        public final Object obj;

        Ref(int refnum, Object obj) {
            this.refnum = refnum;
            this.refcnt = 0;
            this.obj = obj;
        }

        void inc() {
            refcnt++;
        }

        // Package-private access methods matching bytecode
        static int access$100(Ref r) { return r.refcnt; }
        static int access$110(Ref r) { return r.refcnt--; }
    }

    static final class RefMap {
        private int next = 0;
        private int live = 0;
        private int[] keys = new int[16];
        private Ref[] objs = new Ref[16];

        Ref get(int key) {
            int idx = Arrays.binarySearch(keys, 0, next, key);
            if (idx >= 0) return objs[idx];
            return null;
        }

        void remove(int key) {
            int idx = Arrays.binarySearch(keys, 0, next, key);
            if (idx >= 0) {
                objs[idx] = null;
                live--;
            }
        }

        void put(int key, Ref obj) {
            int idx = Arrays.binarySearch(keys, 0, next, key);
            if (idx >= 0) {
                objs[idx] = obj;
            } else {
                if (next >= keys.length) grow();
                int ins = -(idx + 1);
                System.arraycopy(keys, ins, keys, ins + 1, next - ins);
                System.arraycopy(objs, ins, objs, ins + 1, next - ins);
                keys[ins] = key;
                objs[ins] = obj;
                next++;
            }
            live++;
        }

        private void grow() {
            int newLen = roundPow2(keys.length * 2);
            keys = Arrays.copyOf(keys, newLen);
            objs = Arrays.copyOf(objs, newLen);
        }

        private static int roundPow2(int n) {
            n--;
            n |= n >> 1;
            n |= n >> 2;
            n |= n >> 4;
            n |= n >> 8;
            n |= n >> 16;
            return n + 1;
        }
    }

    static final class RefTracker {
        private static final int REF_OFFSET = 42;
        private int next = REF_OFFSET;
        private final RefMap javaObjs = new RefMap();
        private final IdentityHashMap<Object, Integer> javaRefs = new IdentityHashMap<>();

        synchronized int inc(Object o) {
            if (o == null) return NULL_REFNUM;
            Integer existingRef = javaRefs.get(o);
            if (existingRef != null) {
                int refnum = existingRef;
                Ref ref = javaObjs.get(refnum);
                if (ref != null) {
                    ref.inc();
                    return refnum;
                }
            }
            int refnum = next++;
            Ref ref = new Ref(refnum, o);
            ref.inc();
            javaObjs.put(refnum, ref);
            javaRefs.put(o, refnum);
            return refnum;
        }

        synchronized void incRefnum(int refnum) {
            Ref ref = javaObjs.get(refnum);
            if (ref != null) ref.inc();
        }

        synchronized void dec(int refnum) {
            Ref ref = javaObjs.get(refnum);
            if (ref == null) return;
            Ref.access$110(ref); // refcnt--
            if (Ref.access$100(ref) <= 0) {
                javaObjs.remove(refnum);
                javaRefs.remove(ref.obj);
            }
        }

        synchronized Ref get(int refnum) {
            return javaObjs.get(refnum);
        }
    }

    static class GoRef extends PhantomReference<GoObject> {
        final int refnum;

        GoRef(int refnum, GoObject obj, GoRefQueue q) {
            super(obj, q);
            this.refnum = refnum;
        }
    }

    static class GoRefQueue extends ReferenceQueue<GoObject> {
        private final Collection<GoRef> refs = Collections.synchronizedSet(new HashSet<GoRef>());

        void track(int refnum, GoObject obj) {
            refs.add(new GoRef(refnum, obj, this));
        }

        GoRefQueue() {
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (true) {
                        try {
                            GoRef ref = (GoRef) remove();
                            refs.remove(ref);
                            destroyRef(ref.refnum);
                            ref.clear();
                        } catch (InterruptedException e) {
                            // continue
                        }
                    }
                }
            });
            t.setDaemon(true);
            t.setName("GoRefQueue");
            t.start();
        }

        // Package-private access
        static Collection access$200(GoRefQueue q) { return q.refs; }
    }
}
