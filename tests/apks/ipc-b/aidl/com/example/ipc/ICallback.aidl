package com.example.ipc;

/** A's callback, called by B while A waits in IIpc.recurse. */
interface ICallback {
    int call(int depth);
}
