// Copyright 2015 The Go Authors. All rights reserved.
// Use of this source code is governed by a BSD-style license.
package go;

public abstract class Universe {
    private Universe() {}
    public static void touch() {}
    private static native void _init();
    static { _init(); }

    static final class proxyerror extends Exception implements Seq.Proxy, error {
        private final int refnum;

        public final int incRefnum() {
            Seq.incGoRef(refnum, this);
            return refnum;
        }

        proxyerror(int refnum) {
            this.refnum = refnum;
            Seq.trackGoRef(refnum, this);
        }

        @Override
        public String getMessage() {
            return error();
        }

        public native String error();
    }
}
