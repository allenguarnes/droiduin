package android.system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * Linux system calls. Calls on descriptors, file metadata, memory maps and the process go
 * straight to libc through natives that throw {@link ErrnoException} as Android's libcore does;
 * the other path calls go through the JDK's file system API.
 * Android paths ({@code /data}, {@code /storage/emulated/0}) are the prefix's directories
 * ({@code Environment.hostPath}). Files owned by the host user report the app's uid and gid,
 * as an app's own files do on Android. The environment is the process's with
 * {@link #setenv}/{@link #unsetenv} applied on top; native code does not see those changes.
 * Sockets other than {@link #socketpair} and int socket options, and exec, are not implemented.
 */
public final class Os {
    private static final int PAGE_SIZE = 4096;
    /** Variables set (a value) or unset (null) through this class, over the process's. */
    private static final java.util.HashMap<String, String> ENV = new java.util.HashMap<>();
    /** The host user's uid and gid, reported as the app's. */
    private static int sHostUid = -1;
    private static int sHostGid = -1;
    /** glibc's strerror messages for the common errno values. */
    private static final String[] MESSAGES = new String[41];

    static {
        String[][] messages = {
            {"0", "Success"}, {"1", "Operation not permitted"},
            {"2", "No such file or directory"}, {"3", "No such process"},
            {"4", "Interrupted system call"}, {"5", "I/O error"},
            {"6", "No such device or address"}, {"7", "Argument list too long"},
            {"8", "Exec format error"}, {"9", "Bad file descriptor"},
            {"10", "No child processes"}, {"11", "Try again"}, {"12", "Out of memory"},
            {"13", "Permission denied"}, {"14", "Bad address"},
            {"15", "Block device required"}, {"16", "Device or resource busy"},
            {"17", "File exists"}, {"18", "Cross-device link"}, {"19", "No such device"},
            {"20", "Not a directory"}, {"21", "Is a directory"},
            {"22", "Invalid argument"}, {"23", "File table overflow"},
            {"24", "Too many open files"}, {"25", "Not a typewriter"},
            {"26", "Text file busy"}, {"27", "File too large"},
            {"28", "No space left on device"}, {"29", "Illegal seek"},
            {"30", "Read-only file system"}, {"31", "Too many links"}, {"32", "Broken pipe"},
            {"33", "Math argument out of domain of func"},
            {"34", "Math result not representable"}, {"35", "Resource deadlock would occur"},
            {"36", "File name too long"}, {"37", "No record locks available"},
            {"38", "Function not implemented"}, {"39", "Directory not empty"},
            {"40", "Too many symbolic links encountered"},
        };
        for (String[] m : messages) {
            MESSAGES[Integer.parseInt(m[0])] = m[1];
        }
    }

    Os() {
    }
    public static java.io.FileDescriptor accept(java.io.FileDescriptor p0, java.net.InetSocketAddress p1) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#accept(java.io.FileDescriptor,java.net.InetSocketAddress)");
    }
    public static boolean access(String p0, int p1) throws android.system.ErrnoException {
        Path path = path("access", p0);
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.exists(path)) {
            throw new ErrnoException("access", OsConstants.ENOENT);
        }
        if (((p1 & OsConstants.R_OK) != 0 && !Files.isReadable(path))
                || ((p1 & OsConstants.W_OK) != 0 && !Files.isWritable(path))
                || ((p1 & OsConstants.X_OK) != 0 && !Files.isExecutable(path))) {
            throw new ErrnoException("access", OsConstants.EACCES);
        }
        return true;
    }
    public static void bind(java.io.FileDescriptor p0, java.net.InetAddress p1, int p2) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#bind(java.io.FileDescriptor,java.net.InetAddress,int)");
    }
    public static void bind(java.io.FileDescriptor p0, java.net.SocketAddress p1) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#bind(java.io.FileDescriptor,java.net.SocketAddress)");
    }
    public static void chmod(String p0, int p1) throws android.system.ErrnoException {
        try {
            Files.setPosixFilePermissions(path("chmod", p0), permissions(p1));
        } catch (IOException e) {
            throw errno("chmod", e);
        }
    }
    public static void chown(String p0, int p1, int p2) throws android.system.ErrnoException {
        nChown(path("chown", p0).toString(), p1, p2, true);
    }
    public static void close(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        if (!p0.valid()) {
            throw new ErrnoException("close", OsConstants.EBADF);
        }
        try {
            // The JDK's stream closes the descriptor itself and marks it invalid.
            new java.io.FileInputStream(p0).close();
        } catch (IOException e) {
            throw errno("close", e);
        }
    }
    public static void connect(java.io.FileDescriptor p0, java.net.InetAddress p1, int p2) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#connect(java.io.FileDescriptor,java.net.InetAddress,int)");
    }
    public static void connect(java.io.FileDescriptor p0, java.net.SocketAddress p1) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#connect(java.io.FileDescriptor,java.net.SocketAddress)");
    }
    public static java.io.FileDescriptor dup(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        return nDup(p0, -1);
    }
    public static java.io.FileDescriptor dup2(java.io.FileDescriptor p0, int p1) throws android.system.ErrnoException {
        if (p1 < 0) {
            throw new ErrnoException("dup2", OsConstants.EBADF);
        }
        return nDup(p0, p1);
    }
    public static String[] environ() {
        java.util.Map<String, String> env = environment();
        String[] out = new String[env.size()];
        int i = 0;
        for (java.util.Map.Entry<String, String> e : env.entrySet()) {
            out[i++] = e.getKey() + "=" + e.getValue();
        }
        return out;
    }
    public static void execv(String p0, String[] p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#execv(java.lang.String,java.lang.String[])");
    }
    public static void execve(String p0, String[] p1, String[] p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#execve(java.lang.String,java.lang.String[],java.lang.String[])");
    }
    public static void fchmod(java.io.FileDescriptor p0, int p1) throws android.system.ErrnoException {
        nFchmod(p0, p1);
    }
    public static void fchown(java.io.FileDescriptor p0, int p1, int p2) throws android.system.ErrnoException {
        nFchown(p0, p1, p2);
    }
    public static int fcntlInt(java.io.FileDescriptor p0, int p1, int p2) throws android.system.ErrnoException {
        return nFcntl(p0, p1, p2);
    }
    public static void fdatasync(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        nFsync(p0, true);
    }
    public static android.system.StructStat fstat(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        long[] st = new long[16];
        nFstat(p0, st);
        return structStat(st);
    }
    public static android.system.StructStatVfs fstatvfs(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        long[] st = new long[11];
        nStatvfs(null, p0, st);
        return structStatVfs(st);
    }
    public static void fsync(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        nFsync(p0, false);
    }
    public static void ftruncate(java.io.FileDescriptor p0, long p1) throws android.system.ErrnoException {
        nFtruncate(p0, p1);
    }
    public static String gai_strerror(int p0) {
        String name = OsConstants.gaiName(p0);
        return name != null ? name : "Unknown error " + p0;
    }
    public static int getegid() {
        return getgid();
    }
    public static String getenv(String p0) {
        return environment().get(p0);
    }
    public static int geteuid() {
        return getuid();
    }
    public static int getgid() {
        return android.os.Process.myUid();
    }
    public static java.net.SocketAddress getpeername(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#getpeername(java.io.FileDescriptor)");
    }
    public static int getpid() {
        return android.os.Process.myPid();
    }
    public static int getppid() {
        return (int) ProcessHandle.current().parent().map(ProcessHandle::pid).orElse(0L).longValue();
    }
    public static java.net.SocketAddress getsockname(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#getsockname(java.io.FileDescriptor)");
    }
    /** Android's hidden counterpart of {@link #setsockoptInt}. */
    @droiduin.Internal
    public static int getsockoptInt(java.io.FileDescriptor fd, int level, int option) throws android.system.ErrnoException {
        return nGetsockoptInt(fd, level, option);
    }
    public static android.system.StructTimeval getsockoptTimeval(java.io.FileDescriptor p0, int p1, int p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#getsockoptTimeval(java.io.FileDescriptor,int,int)");
    }
    public static int gettid() {
        return android.os.Process.myTid();
    }
    public static int getuid() {
        return android.os.Process.myUid();
    }
    public static byte[] getxattr(String p0, String p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#getxattr(java.lang.String,java.lang.String)");
    }
    public static String if_indextoname(int p0) {
        throw new droiduin.NotImplemented("android.system.Os#if_indextoname(int)");
    }
    public static int if_nametoindex(String p0) {
        throw new droiduin.NotImplemented("android.system.Os#if_nametoindex(java.lang.String)");
    }
    public static java.net.InetAddress inet_pton(int p0, String p1) {
        throw new droiduin.NotImplemented("android.system.Os#inet_pton(int,java.lang.String)");
    }
    public static boolean isatty(java.io.FileDescriptor p0) {
        return nIsatty(p0);
    }
    public static void kill(int p0, int p1) throws android.system.ErrnoException {
        nKill(p0, p1);
    }
    public static void lchown(String p0, int p1, int p2) throws android.system.ErrnoException {
        nChown(path("lchown", p0).toString(), p1, p2, false);
    }
    public static void link(String p0, String p1) throws android.system.ErrnoException {
        try {
            Files.createLink(path("link", p1), path("link", p0));
        } catch (IOException e) {
            throw errno("link", e);
        }
    }
    public static void listen(java.io.FileDescriptor p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#listen(java.io.FileDescriptor,int)");
    }
    public static String[] listxattr(String p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#listxattr(java.lang.String)");
    }
    public static long lseek(java.io.FileDescriptor p0, long p1, int p2) throws android.system.ErrnoException {
        return nLseek(p0, p1, p2);
    }
    public static android.system.StructStat lstat(String p0) throws android.system.ErrnoException {
        return stat(p0, false);
    }
    public static java.io.FileDescriptor memfd_create(String p0, int p1) throws android.system.ErrnoException {
        return nMemfdCreate(p0, p1);
    }
    public static void mincore(long p0, long p1, byte[] p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#mincore(long,long,byte[])");
    }
    public static void mkdir(String p0, int p1) throws android.system.ErrnoException {
        try {
            Files.createDirectory(path("mkdir", p0),
                    java.nio.file.attribute.PosixFilePermissions.asFileAttribute(permissions(p1)));
        } catch (IOException e) {
            throw errno("mkdir", e);
        }
    }
    public static void mkfifo(String p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#mkfifo(java.lang.String,int)");
    }
    public static void mlock(long p0, long p1) throws android.system.ErrnoException {
        nMemory(MLOCK, p0, p1, 0);
    }
    public static long mmap(long p0, long p1, int p2, int p3, java.io.FileDescriptor p4, long p5) throws android.system.ErrnoException {
        return nMmap(p0, p1, p2, p3, p4, p5);
    }
    public static void msync(long p0, long p1, int p2) throws android.system.ErrnoException {
        nMemory(MSYNC, p0, p1, p2);
    }
    public static void munlock(long p0, long p1) throws android.system.ErrnoException {
        nMemory(MUNLOCK, p0, p1, 0);
    }
    public static void munmap(long p0, long p1) throws android.system.ErrnoException {
        nMemory(MUNMAP, p0, p1, 0);
    }
    public static java.io.FileDescriptor open(String p0, int p1, int p2) throws android.system.ErrnoException {
        return nOpen(path("open", p0).toString(), p1, p2);
    }
    public static java.io.FileDescriptor[] pipe() throws android.system.ErrnoException {
        java.io.FileDescriptor read = new java.io.FileDescriptor();
        java.io.FileDescriptor write = new java.io.FileDescriptor();
        nPipe(read, write);
        return new java.io.FileDescriptor[] {read, write};
    }
    /**
     * poll(2) over the structs up to the first null one (Android allows trailing nulls); a
     * null or closed {@code fd} is skipped. Sets each struct's {@code revents}; an interrupted
     * call resumes with the time left.
     */
    public static int poll(android.system.StructPollfd[] p0, int p1) throws android.system.ErrnoException {
        int count = 0;
        while (count < p0.length && p0[count] != null) count++;
        java.io.FileDescriptor[] fds = new java.io.FileDescriptor[count];
        short[] events = new short[count];
        short[] revents = new short[count];
        for (int i = 0; i < count; i++) {
            fds[i] = p0[i].fd;
            events[i] = p0[i].events;
        }
        int rc = nPoll(fds, events, revents, p1);
        for (int i = 0; i < count; i++) {
            p0[i].revents = revents[i];
        }
        return rc;
    }
    public static void posix_fallocate(java.io.FileDescriptor p0, long p1, long p2) throws android.system.ErrnoException {
        nPosixFallocate(p0, p1, p2);
    }
    public static int prctl(int p0, long p1, long p2, long p3, long p4) throws android.system.ErrnoException {
        return nPrctl(p0, p1, p2, p3, p4);
    }
    public static int pread(java.io.FileDescriptor p0, java.nio.ByteBuffer p1, long p2) throws android.system.ErrnoException, java.io.InterruptedIOException {
        return io(PREAD, p0, p1, p2);
    }
    public static int pread(java.io.FileDescriptor p0, byte[] p1, int p2, int p3, long p4) throws android.system.ErrnoException, java.io.InterruptedIOException {
        return io(PREAD, p0, p1, p2, p3, p4);
    }
    public static int pwrite(java.io.FileDescriptor p0, java.nio.ByteBuffer p1, long p2) throws android.system.ErrnoException, java.io.InterruptedIOException {
        return io(PWRITE, p0, p1, p2);
    }
    public static int pwrite(java.io.FileDescriptor p0, byte[] p1, int p2, int p3, long p4) throws android.system.ErrnoException, java.io.InterruptedIOException {
        return io(PWRITE, p0, p1, p2, p3, p4);
    }
    public static int read(java.io.FileDescriptor p0, java.nio.ByteBuffer p1) throws android.system.ErrnoException, java.io.InterruptedIOException {
        return io(READ, p0, p1, 0);
    }
    public static int read(java.io.FileDescriptor p0, byte[] p1, int p2, int p3) throws android.system.ErrnoException, java.io.InterruptedIOException {
        return io(READ, p0, p1, p2, p3, 0);
    }
    public static String readlink(String p0) throws android.system.ErrnoException {
        try {
            return Files.readSymbolicLink(path("readlink", p0)).toString();
        } catch (IOException e) {
            throw errno("readlink", e);
        }
    }
    public static int readv(java.io.FileDescriptor p0, Object[] p1, int[] p2, int[] p3) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#readv(java.io.FileDescriptor,java.lang.Object[],int[],int[])");
    }
    public static int recvfrom(java.io.FileDescriptor p0, java.nio.ByteBuffer p1, int p2, java.net.InetSocketAddress p3) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#recvfrom(java.io.FileDescriptor,java.nio.ByteBuffer,int,java.net.InetSocketAddress)");
    }
    public static int recvfrom(java.io.FileDescriptor p0, byte[] p1, int p2, int p3, int p4, java.net.InetSocketAddress p5) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#recvfrom(java.io.FileDescriptor,byte[],int,int,int,java.net.InetSocketAddress)");
    }
    public static int recvmsg(java.io.FileDescriptor p0, android.system.StructMsghdr p1, int p2) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#recvmsg(java.io.FileDescriptor,android.system.StructMsghdr,int)");
    }
    public static void remove(String p0) throws android.system.ErrnoException {
        try {
            Files.delete(path("remove", p0));
        } catch (IOException e) {
            throw errno("remove", e);
        }
    }
    public static void removexattr(String p0, String p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#removexattr(java.lang.String,java.lang.String)");
    }
    public static void rename(String p0, String p1) throws android.system.ErrnoException {
        try {
            Files.move(path("rename", p0), path("rename", p1),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw errno("rename", e);
        }
    }
    public static long sendfile(java.io.FileDescriptor p0, java.io.FileDescriptor p1, android.system.Int64Ref p2, long p3) throws android.system.ErrnoException {
        long[] offset = p2 != null ? new long[] {p2.value} : null;
        long sent = nSendfile(p0, p1, offset, p3);
        if (p2 != null) {
            p2.value = offset[0];
        }
        return sent;
    }
    public static int sendmsg(java.io.FileDescriptor p0, android.system.StructMsghdr p1, int p2) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#sendmsg(java.io.FileDescriptor,android.system.StructMsghdr,int)");
    }
    public static int sendto(java.io.FileDescriptor p0, java.nio.ByteBuffer p1, int p2, java.net.InetAddress p3, int p4) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#sendto(java.io.FileDescriptor,java.nio.ByteBuffer,int,java.net.InetAddress,int)");
    }
    public static int sendto(java.io.FileDescriptor p0, byte[] p1, int p2, int p3, int p4, java.net.InetAddress p5, int p6) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#sendto(java.io.FileDescriptor,byte[],int,int,int,java.net.InetAddress,int)");
    }
    public static int sendto(java.io.FileDescriptor p0, byte[] p1, int p2, int p3, int p4, java.net.SocketAddress p5) throws android.system.ErrnoException, java.net.SocketException {
        throw new droiduin.NotImplemented("android.system.Os#sendto(java.io.FileDescriptor,byte[],int,int,int,java.net.SocketAddress)");
    }
    @Deprecated public static void setegid(int p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setegid(int)");
    }
    public static void setenv(String p0, String p1, boolean p2) throws android.system.ErrnoException {
        if (p0 == null || p0.isEmpty() || p0.indexOf('=') >= 0) {
            throw new ErrnoException("setenv", OsConstants.EINVAL);
        }
        synchronized (ENV) {
            if (p2 || getenv(p0) == null) {
                ENV.put(p0, p1);
            }
        }
    }
    @Deprecated public static void seteuid(int p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#seteuid(int)");
    }
    @Deprecated public static void setgid(int p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setgid(int)");
    }
    public static int setsid() throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setsid()");
    }
    public static void setsockoptInt(java.io.FileDescriptor p0, int p1, int p2, int p3) throws android.system.ErrnoException {
        nSetsockoptInt(p0, p1, p2, p3);
    }
    public static void setsockoptTimeval(java.io.FileDescriptor p0, int p1, int p2, android.system.StructTimeval p3) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setsockoptTimeval(java.io.FileDescriptor,int,int,android.system.StructTimeval)");
    }
    @Deprecated public static void setuid(int p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setuid(int)");
    }
    public static void setxattr(String p0, String p1, byte[] p2, int p3) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#setxattr(java.lang.String,java.lang.String,byte[],int)");
    }
    public static void shutdown(java.io.FileDescriptor p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#shutdown(java.io.FileDescriptor,int)");
    }
    public static java.io.FileDescriptor socket(int p0, int p1, int p2) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#socket(int,int,int)");
    }
    public static void socketpair(int p0, int p1, int p2, java.io.FileDescriptor p3, java.io.FileDescriptor p4) throws android.system.ErrnoException {
        java.util.Objects.requireNonNull(p3, "fd1");
        java.util.Objects.requireNonNull(p4, "fd2");
        nSocketpair(p0, p1, p2, p3, p4);
    }
    public static android.system.StructStat stat(String p0) throws android.system.ErrnoException {
        return stat(p0, true);
    }
    public static android.system.StructStatVfs statvfs(String p0) throws android.system.ErrnoException {
        long[] st = new long[11];
        nStatvfs(path("statvfs", p0).toString(), null, st);
        return structStatVfs(st);
    }
    public static String strerror(int p0) {
        String message = p0 >= 0 && p0 < MESSAGES.length ? MESSAGES[p0] : null;
        return message != null ? message : "Unknown error " + p0;
    }
    public static String strsignal(int p0) {
        throw new droiduin.NotImplemented("android.system.Os#strsignal(int)");
    }
    public static void symlink(String p0, String p1) throws android.system.ErrnoException {
        try {
            Files.createSymbolicLink(path("symlink", p1), Path.of(p0));
        } catch (IOException e) {
            throw errno("symlink", e);
        }
    }
    public static long sysconf(int p0) {
        return switch (p0) {
            case OsConstants._SC_PAGESIZE -> PAGE_SIZE;
            // libc's, as the app's native code reads them (not the JDK's narrowed count).
            case OsConstants._SC_NPROCESSORS_CONF, OsConstants._SC_NPROCESSORS_ONLN ->
                    nSysconf(p0);
            case OsConstants._SC_CLK_TCK -> 100;
            case OsConstants._SC_PHYS_PAGES -> memPages("MemTotal:");
            case OsConstants._SC_AVPHYS_PAGES -> memPages("MemAvailable:");
            case OsConstants._SC_OPEN_MAX -> 32768;
            case OsConstants._SC_ARG_MAX -> 131072;
            default -> -1; // as libc for an unknown name (EINVAL)
        };
    }
    public static void tcdrain(java.io.FileDescriptor p0) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#tcdrain(java.io.FileDescriptor)");
    }
    public static void tcsendbreak(java.io.FileDescriptor p0, int p1) throws android.system.ErrnoException {
        throw new droiduin.NotImplemented("android.system.Os#tcsendbreak(java.io.FileDescriptor,int)");
    }
    public static int umask(int p0) {
        return nUmask(p0);
    }
    public static android.system.StructUtsname uname() {
        // The kernel's machine name, as native uname gives it; not an ABI name.
        String abi = android.os.Build.CPU_ABI;
        return new StructUtsname("Linux", "localhost", proc("/proc/sys/kernel/osrelease"),
                proc("/proc/sys/kernel/version"), abi.equals("arm64-v8a") ? "aarch64" : abi);
    }
    public static void unsetenv(String p0) throws android.system.ErrnoException {
        if (p0 == null || p0.isEmpty() || p0.indexOf('=') >= 0) {
            throw new ErrnoException("unsetenv", OsConstants.EINVAL);
        }
        synchronized (ENV) {
            ENV.put(p0, null);
        }
    }
    public static int write(java.io.FileDescriptor p0, java.nio.ByteBuffer p1) throws android.system.ErrnoException, java.io.InterruptedIOException {
        return io(WRITE, p0, p1, 0);
    }
    public static int write(java.io.FileDescriptor p0, byte[] p1, int p2, int p3) throws android.system.ErrnoException, java.io.InterruptedIOException {
        return io(WRITE, p0, p1, p2, p3, 0);
    }
    public static int writev(java.io.FileDescriptor p0, Object[] p1, int[] p2, int[] p3) throws android.system.ErrnoException, java.io.InterruptedIOException {
        throw new droiduin.NotImplemented("android.system.Os#writev(java.io.FileDescriptor,java.lang.Object[],int[],int[])");
    }

    /** The process's environment with this class's changes. */
    private static java.util.Map<String, String> environment() {
        java.util.TreeMap<String, String> env = new java.util.TreeMap<>(System.getenv());
        synchronized (ENV) {
            ENV.forEach((name, value) -> {
                if (value != null) {
                    env.put(name, value);
                } else {
                    env.remove(name);
                }
            });
        }
        return env;
    }

    /**
     * The host path for {@code path}. The empty path fails with {@code ENOENT}, as the system
     * call does on Android: {@code java.nio.file} would act on the current directory.
     */
    private static Path path(String function, String path) throws ErrnoException {
        if (path.isEmpty()) {
            throw new ErrnoException(function, OsConstants.ENOENT);
        }
        return android.os.Environment.hostPath(path).toPath();
    }

    private static java.util.Set<java.nio.file.attribute.PosixFilePermission> permissions(
            int mode) {
        java.util.EnumSet<java.nio.file.attribute.PosixFilePermission> out =
                java.util.EnumSet.noneOf(java.nio.file.attribute.PosixFilePermission.class);
        java.nio.file.attribute.PosixFilePermission[] all =
                java.nio.file.attribute.PosixFilePermission.values();
        // OWNER_READ .. OTHERS_EXECUTE map to bits 0400 .. 0001.
        for (int i = 0; i < all.length; i++) {
            if ((mode & (0400 >> i)) != 0) {
                out.add(all[i]);
            }
        }
        return out;
    }

    /** The errno a failed JDK file call stands for. */
    private static ErrnoException errno(String function, IOException e) {
        int errno;
        if (e instanceof java.nio.file.NoSuchFileException) {
            errno = OsConstants.ENOENT;
        } else if (e instanceof java.nio.file.FileAlreadyExistsException) {
            errno = OsConstants.EEXIST;
        } else if (e instanceof java.nio.file.AccessDeniedException) {
            errno = OsConstants.EACCES;
        } else if (e instanceof java.nio.file.NotDirectoryException) {
            errno = OsConstants.ENOTDIR;
        } else if (e instanceof java.nio.file.DirectoryNotEmptyException) {
            errno = OsConstants.ENOTEMPTY;
        } else if (e instanceof java.nio.file.NotLinkException) {
            errno = OsConstants.EINVAL;
        } else if (e instanceof java.nio.file.FileSystemLoopException) {
            errno = OsConstants.ELOOP;
        } else if (e instanceof java.nio.file.AtomicMoveNotSupportedException) {
            errno = OsConstants.EXDEV;
        } else {
            errno = OsConstants.EIO;
        }
        return new ErrnoException(function, errno, e);
    }

    /** stat(2), or lstat(2) unless {@code follow}. */
    private static StructStat stat(String path, boolean follow) throws ErrnoException {
        long[] st = new long[16];
        nStat(path(follow ? "stat" : "lstat", path).toString(), follow, st);
        return structStat(st);
    }

    /** The {@code StructStat} for the fields {@code nStat}/{@code nFstat} fill. */
    private static StructStat structStat(long[] st) throws ErrnoException {
        int uid;
        int gid;
        try {
            uid = appId((int) st[4], true);
            gid = appId((int) st[5], false);
        } catch (IOException e) {
            throw errno("stat", e);
        }
        return new StructStat(st[0], st[1], (int) st[2], st[3], uid, gid, st[6], st[7],
                new StructTimespec(st[8], st[9]), new StructTimespec(st[10], st[11]),
                new StructTimespec(st[12], st[13]), st[14], st[15]);
    }

    private static StructStatVfs structStatVfs(long[] st) {
        return new StructStatVfs(st[0], st[1], st[2], st[3], st[4], st[5], st[6], st[7], st[8],
                st[9], st[10]);
    }

    /** read/write/pread/pwrite of an array range. */
    private static int io(int op, java.io.FileDescriptor fd, byte[] bytes, int offset,
            int count, long position) throws ErrnoException {
        java.util.Objects.checkFromIndexSize(offset, count, bytes.length);
        return nIo(op, fd, bytes, false, offset, count, position);
    }

    /**
     * read/write/pread/pwrite of a buffer's remaining bytes, advancing its position by the
     * bytes moved, as Android.
     */
    private static int io(int op, java.io.FileDescriptor fd, java.nio.ByteBuffer buffer,
            long position) throws ErrnoException {
        if ((op == READ || op == PREAD) && buffer.isReadOnly()) {
            throw new java.nio.ReadOnlyBufferException();
        }
        int done;
        if (buffer.isDirect()) {
            done = nIo(op, fd, buffer, true, buffer.position(), buffer.remaining(), position);
        } else if (buffer.hasArray()) {
            done = nIo(op, fd, buffer.array(), false, buffer.arrayOffset() + buffer.position(),
                    buffer.remaining(), position);
        } else {
            // A read-only heap buffer being written: through a copy.
            byte[] copy = new byte[buffer.remaining()];
            buffer.duplicate().get(copy);
            done = nIo(op, fd, copy, false, 0, copy.length, position);
        }
        buffer.position(buffer.position() + done);
        return done;
    }

    private static final int READ = 0;
    private static final int WRITE = 1;
    private static final int PREAD = 2;
    private static final int PWRITE = 3;
    private static final int MUNMAP = 0;
    private static final int MSYNC = 1;
    private static final int MLOCK = 2;
    private static final int MUNLOCK = 3;

    // libc calls (crates/droiduin/src/natives/os): they throw ErrnoException.
    private static native java.io.FileDescriptor nOpen(String path, int flags, int mode)
            throws ErrnoException;
    private static native int nIo(int op, java.io.FileDescriptor fd, Object buffer,
            boolean direct, int offset, int count, long position) throws ErrnoException;
    private static native long nLseek(java.io.FileDescriptor fd, long offset, int whence)
            throws ErrnoException;
    private static native void nStat(String path, boolean follow, long[] out)
            throws ErrnoException;
    private static native void nFstat(java.io.FileDescriptor fd, long[] out)
            throws ErrnoException;
    private static native void nStatvfs(String path, java.io.FileDescriptor fd, long[] out)
            throws ErrnoException;
    private static native void nFsync(java.io.FileDescriptor fd, boolean dataOnly)
            throws ErrnoException;
    private static native void nFtruncate(java.io.FileDescriptor fd, long length)
            throws ErrnoException;
    private static native void nPosixFallocate(java.io.FileDescriptor fd, long offset,
            long length) throws ErrnoException;
    private static native int nFcntl(java.io.FileDescriptor fd, int cmd, int arg)
            throws ErrnoException;
    private static native java.io.FileDescriptor nDup(java.io.FileDescriptor fd, int target)
            throws ErrnoException;
    private static native void nPipe(java.io.FileDescriptor read, java.io.FileDescriptor write)
            throws ErrnoException;
    private static native void nFchmod(java.io.FileDescriptor fd, int mode)
            throws ErrnoException;
    private static native void nFchown(java.io.FileDescriptor fd, int uid, int gid)
            throws ErrnoException;
    private static native void nChown(String path, int uid, int gid, boolean follow)
            throws ErrnoException;
    private static native boolean nIsatty(java.io.FileDescriptor fd);
    private static native long nSendfile(java.io.FileDescriptor out, java.io.FileDescriptor in,
            long[] offset, long count) throws ErrnoException;
    private static native java.io.FileDescriptor nMemfdCreate(String name, int flags)
            throws ErrnoException;
    private static native void nSocketpair(int domain, int type, int protocol,
            java.io.FileDescriptor fd1, java.io.FileDescriptor fd2) throws ErrnoException;
    private static native int nGetsockoptInt(java.io.FileDescriptor fd, int level, int option)
            throws ErrnoException;
    private static native void nSetsockoptInt(java.io.FileDescriptor fd, int level, int option,
            int value) throws ErrnoException;
    private static native long nMmap(long address, long length, int prot, int flags,
            java.io.FileDescriptor fd, long offset) throws ErrnoException;
    private static native void nMemory(int op, long address, long length, int flags)
            throws ErrnoException;
    private static native int nPrctl(int option, long arg2, long arg3, long arg4, long arg5)
            throws ErrnoException;
    private static native void nKill(int pid, int signal) throws ErrnoException;
    private static native int nUmask(int mask);
    private static native long nSysconf(int name);
    private static native int nPoll(java.io.FileDescriptor[] fds, short[] events,
            short[] revents, int timeoutMs)
            throws ErrnoException;

    /** The app's uid or gid for the host user's, else {@code id}. */
    private static synchronized int appId(int id, boolean uid) throws IOException {
        if (sHostUid < 0) {
            sHostUid = (Integer) Files.getAttribute(Path.of("/proc/self"), "unix:uid");
            sHostGid = (Integer) Files.getAttribute(Path.of("/proc/self"), "unix:gid");
        }
        return id == (uid ? sHostUid : sHostGid) ? android.os.Process.myUid() : id;
    }

    /** A {@code /proc/meminfo} field in pages, or -1. */
    private static long memPages(String field) {
        try {
            for (String line : Files.readAllLines(Path.of("/proc/meminfo"))) {
                if (line.startsWith(field)) {
                    return Long.parseLong(line.substring(field.length()).trim().split(" ")[0])
                            * 1024 / PAGE_SIZE;
                }
            }
        } catch (IOException | RuntimeException e) {
            // Unreadable: as for a missing field.
        }
        return -1;
    }

    private static String proc(String file) {
        try {
            return Files.readString(Path.of(file)).trim();
        } catch (IOException e) {
            return "";
        }
    }
}
