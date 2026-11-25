package com.example.ipc;

import com.example.ipc.ICallback;

/** The service the ipc-b test app registers and ipc-a calls (tests/framework/ipc.sh). */
interface IIpc {
    int add(int a, int b);
    oneway void post(int n);
    /** Once `expect` posts arrived: whether they came in order, and how many. */
    String posted(int expect);
    int callerUid();
    String callerPackage();
    int myUid();
    /** cb.call(depth) + 1. */
    int recurse(ICallback cb, int depth);
    String readFd(in ParcelFileDescriptor fd);
    /** The read end of a pipe holding `content`. */
    ParcelFileDescriptor pipeWith(String content);
    IBinder newToken();
    IBinder sameToken();
    /** Tokens from newToken still reachable in B, after a GC. */
    int liveTokens();
    byte[] echo(in byte[] data);
    void hold(IBinder b);
    /** Whether `b` is the binder last held (the same proxy object). */
    boolean same(IBinder b);
    oneway void die();
}
