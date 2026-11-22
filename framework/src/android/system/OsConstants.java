package android.system;

/**
 * Constants for {@link Os}, with the host's Linux x86_64 values (from the glibc and kernel
 * headers; the same as bionic's except the {@code _SC_*} names, which only {@link Os#sysconf}
 * reads). The wait-status and file-mode helpers are the C macros.
 */
public final class OsConstants {
    public static final int AF_INET = 2;
    public static final int AF_INET6 = 10;
    public static final int AF_NETLINK = 16;
    public static final int AF_PACKET = 17;
    public static final int AF_UNIX = 1;
    public static final int AF_UNSPEC = 0;
    public static final int AF_VSOCK = 40;
    public static final int AI_ADDRCONFIG = 32;
    public static final int AI_ALL = 16;
    public static final int AI_CANONNAME = 2;
    public static final int AI_NUMERICHOST = 4;
    public static final int AI_NUMERICSERV = 1024;
    public static final int AI_PASSIVE = 1;
    public static final int AI_V4MAPPED = 8;
    public static final int ARPHRD_ETHER = 1;
    public static final int CAP_AUDIT_CONTROL = 30;
    public static final int CAP_AUDIT_WRITE = 29;
    public static final int CAP_BLOCK_SUSPEND = 36;
    public static final int CAP_CHOWN = 0;
    public static final int CAP_DAC_OVERRIDE = 1;
    public static final int CAP_DAC_READ_SEARCH = 2;
    public static final int CAP_FOWNER = 3;
    public static final int CAP_FSETID = 4;
    public static final int CAP_IPC_LOCK = 14;
    public static final int CAP_IPC_OWNER = 15;
    public static final int CAP_KILL = 5;
    public static final int CAP_LAST_CAP = 40;
    public static final int CAP_LEASE = 28;
    public static final int CAP_LINUX_IMMUTABLE = 9;
    public static final int CAP_MAC_ADMIN = 33;
    public static final int CAP_MAC_OVERRIDE = 32;
    public static final int CAP_MKNOD = 27;
    public static final int CAP_NET_ADMIN = 12;
    public static final int CAP_NET_BIND_SERVICE = 10;
    public static final int CAP_NET_BROADCAST = 11;
    public static final int CAP_NET_RAW = 13;
    public static final int CAP_SETFCAP = 31;
    public static final int CAP_SETGID = 6;
    public static final int CAP_SETPCAP = 8;
    public static final int CAP_SETUID = 7;
    public static final int CAP_SYSLOG = 34;
    public static final int CAP_SYS_ADMIN = 21;
    public static final int CAP_SYS_BOOT = 22;
    public static final int CAP_SYS_CHROOT = 18;
    public static final int CAP_SYS_MODULE = 16;
    public static final int CAP_SYS_NICE = 23;
    public static final int CAP_SYS_PACCT = 20;
    public static final int CAP_SYS_PTRACE = 19;
    public static final int CAP_SYS_RAWIO = 17;
    public static final int CAP_SYS_RESOURCE = 24;
    public static final int CAP_SYS_TIME = 25;
    public static final int CAP_SYS_TTY_CONFIG = 26;
    public static final int CAP_WAKE_ALARM = 35;
    public static final int E2BIG = 7;
    public static final int EACCES = 13;
    public static final int EADDRINUSE = 98;
    public static final int EADDRNOTAVAIL = 99;
    public static final int EAFNOSUPPORT = 97;
    public static final int EAGAIN = 11;
    public static final int EAI_AGAIN = -3;
    public static final int EAI_BADFLAGS = -1;
    public static final int EAI_FAIL = -4;
    public static final int EAI_FAMILY = -6;
    public static final int EAI_MEMORY = -10;
    public static final int EAI_NODATA = -5;
    public static final int EAI_NONAME = -2;
    public static final int EAI_OVERFLOW = -12;
    public static final int EAI_SERVICE = -8;
    public static final int EAI_SOCKTYPE = -7;
    public static final int EAI_SYSTEM = -11;
    public static final int EALREADY = 114;
    public static final int EBADF = 9;
    public static final int EBADMSG = 74;
    public static final int EBUSY = 16;
    public static final int ECANCELED = 125;
    public static final int ECHILD = 10;
    public static final int ECONNABORTED = 103;
    public static final int ECONNREFUSED = 111;
    public static final int ECONNRESET = 104;
    public static final int EDEADLK = 35;
    public static final int EDESTADDRREQ = 89;
    public static final int EDOM = 33;
    public static final int EDQUOT = 122;
    public static final int EEXIST = 17;
    public static final int EFAULT = 14;
    public static final int EFBIG = 27;
    public static final int EHOSTUNREACH = 113;
    public static final int EIDRM = 43;
    public static final int EILSEQ = 84;
    public static final int EINPROGRESS = 115;
    public static final int EINTR = 4;
    public static final int EINVAL = 22;
    public static final int EIO = 5;
    public static final int EISCONN = 106;
    public static final int EISDIR = 21;
    public static final int ELOOP = 40;
    public static final int EMFILE = 24;
    public static final int EMLINK = 31;
    public static final int EMSGSIZE = 90;
    public static final int EMULTIHOP = 72;
    public static final int ENAMETOOLONG = 36;
    public static final int ENETDOWN = 100;
    public static final int ENETRESET = 102;
    public static final int ENETUNREACH = 101;
    public static final int ENFILE = 23;
    public static final int ENOBUFS = 105;
    public static final int ENODATA = 61;
    public static final int ENODEV = 19;
    public static final int ENOENT = 2;
    public static final int ENOEXEC = 8;
    public static final int ENOLCK = 37;
    public static final int ENOLINK = 67;
    public static final int ENOMEM = 12;
    public static final int ENOMSG = 42;
    public static final int ENONET = 64;
    public static final int ENOPROTOOPT = 92;
    public static final int ENOSPC = 28;
    public static final int ENOSR = 63;
    public static final int ENOSTR = 60;
    public static final int ENOSYS = 38;
    public static final int ENOTCONN = 107;
    public static final int ENOTDIR = 20;
    public static final int ENOTEMPTY = 39;
    public static final int ENOTSOCK = 88;
    public static final int ENOTSUP = 95;
    public static final int ENOTTY = 25;
    public static final int ENXIO = 6;
    public static final int EOPNOTSUPP = 95;
    public static final int EOVERFLOW = 75;
    public static final int EPERM = 1;
    public static final int EPIPE = 32;
    public static final int EPROTO = 71;
    public static final int EPROTONOSUPPORT = 93;
    public static final int EPROTOTYPE = 91;
    public static final int ERANGE = 34;
    public static final int EROFS = 30;
    public static final int ESPIPE = 29;
    public static final int ESRCH = 3;
    public static final int ESTALE = 116;
    public static final int ETH_P_ALL = 3;
    public static final int ETH_P_ARP = 2054;
    public static final int ETH_P_IP = 2048;
    public static final int ETH_P_IPV6 = 34525;
    public static final int ETIME = 62;
    public static final int ETIMEDOUT = 110;
    public static final int ETXTBSY = 26;
    public static final int EXDEV = 18;
    public static final int EXIT_FAILURE = 1;
    public static final int EXIT_SUCCESS = 0;
    public static final int FD_CLOEXEC = 1;
    public static final int FIONREAD = 21531;
    public static final int F_DUPFD = 0;
    public static final int F_DUPFD_CLOEXEC = 1030;
    public static final int F_GETFD = 1;
    public static final int F_GETFL = 3;
    public static final int F_GETLK = 5;
    public static final int F_GETLK64 = 5;
    public static final int F_GETOWN = 9;
    public static final int F_OK = 0;
    public static final int F_RDLCK = 0;
    public static final int F_SETFD = 2;
    public static final int F_SETFL = 4;
    public static final int F_SETLK = 6;
    public static final int F_SETLK64 = 6;
    public static final int F_SETLKW = 7;
    public static final int F_SETLKW64 = 7;
    public static final int F_SETOWN = 8;
    public static final int F_UNLCK = 2;
    public static final int F_WRLCK = 1;
    public static final int ICMP6_ECHO_REPLY = 129;
    public static final int ICMP6_ECHO_REQUEST = 128;
    public static final int ICMP_ECHO = 8;
    public static final int ICMP_ECHOREPLY = 0;
    public static final int IFA_F_DADFAILED = 8;
    public static final int IFA_F_DEPRECATED = 32;
    public static final int IFA_F_HOMEADDRESS = 16;
    public static final int IFA_F_MANAGETEMPADDR = 256;
    public static final int IFA_F_NODAD = 2;
    public static final int IFA_F_NOPREFIXROUTE = 512;
    public static final int IFA_F_OPTIMISTIC = 4;
    public static final int IFA_F_PERMANENT = 128;
    public static final int IFA_F_SECONDARY = 1;
    public static final int IFA_F_TEMPORARY = 1;
    public static final int IFA_F_TENTATIVE = 64;
    public static final int IFF_ALLMULTI = 512;
    public static final int IFF_AUTOMEDIA = 16384;
    public static final int IFF_BROADCAST = 2;
    public static final int IFF_DEBUG = 4;
    public static final int IFF_DYNAMIC = 32768;
    public static final int IFF_LOOPBACK = 8;
    public static final int IFF_MASTER = 1024;
    public static final int IFF_MULTICAST = 4096;
    public static final int IFF_NOARP = 128;
    public static final int IFF_NOTRAILERS = 32;
    public static final int IFF_POINTOPOINT = 16;
    public static final int IFF_PORTSEL = 8192;
    public static final int IFF_PROMISC = 256;
    public static final int IFF_RUNNING = 64;
    public static final int IFF_SLAVE = 2048;
    public static final int IFF_UP = 1;
    public static final int IPPROTO_ESP = 50;
    public static final int IPPROTO_ICMP = 1;
    public static final int IPPROTO_ICMPV6 = 58;
    public static final int IPPROTO_IP = 0;
    public static final int IPPROTO_IPV6 = 41;
    public static final int IPPROTO_RAW = 255;
    public static final int IPPROTO_TCP = 6;
    public static final int IPPROTO_UDP = 17;
    public static final int IPV6_CHECKSUM = 7;
    public static final int IPV6_MULTICAST_HOPS = 18;
    public static final int IPV6_MULTICAST_IF = 17;
    public static final int IPV6_MULTICAST_LOOP = 19;
    public static final int IPV6_PKTINFO = 50;
    public static final int IPV6_RECVDSTOPTS = 58;
    public static final int IPV6_RECVHOPLIMIT = 51;
    public static final int IPV6_RECVHOPOPTS = 53;
    public static final int IPV6_RECVPKTINFO = 49;
    public static final int IPV6_RECVRTHDR = 56;
    public static final int IPV6_RECVTCLASS = 66;
    public static final int IPV6_TCLASS = 67;
    public static final int IPV6_UNICAST_HOPS = 16;
    public static final int IPV6_V6ONLY = 26;
    public static final int IP_MULTICAST_IF = 32;
    public static final int IP_MULTICAST_LOOP = 34;
    public static final int IP_MULTICAST_TTL = 33;
    public static final int IP_TOS = 1;
    public static final int IP_TTL = 2;
    public static final int MAP_ANONYMOUS = 32;
    public static final int MAP_FIXED = 16;
    public static final int MAP_PRIVATE = 2;
    public static final int MAP_SHARED = 1;
    public static final int MCAST_BLOCK_SOURCE = 43;
    public static final int MCAST_JOIN_GROUP = 42;
    public static final int MCAST_JOIN_SOURCE_GROUP = 46;
    public static final int MCAST_LEAVE_GROUP = 45;
    public static final int MCAST_LEAVE_SOURCE_GROUP = 47;
    public static final int MCAST_UNBLOCK_SOURCE = 44;
    public static final int MCL_CURRENT = 1;
    public static final int MCL_FUTURE = 2;
    public static final int MFD_CLOEXEC = 1;
    public static final int MSG_CTRUNC = 8;
    public static final int MSG_DONTROUTE = 4;
    public static final int MSG_EOR = 128;
    public static final int MSG_OOB = 1;
    public static final int MSG_PEEK = 2;
    public static final int MSG_TRUNC = 32;
    public static final int MSG_WAITALL = 256;
    public static final int MS_ASYNC = 1;
    public static final int MS_INVALIDATE = 2;
    public static final int MS_SYNC = 4;
    public static final int NETLINK_INET_DIAG = 4;
    public static final int NETLINK_NETFILTER = 12;
    public static final int NETLINK_ROUTE = 0;
    public static final int NETLINK_XFRM = 6;
    public static final int NI_DGRAM = 16;
    public static final int NI_NAMEREQD = 8;
    public static final int NI_NOFQDN = 4;
    public static final int NI_NUMERICHOST = 1;
    public static final int NI_NUMERICSERV = 2;
    public static final int O_ACCMODE = 3;
    public static final int O_APPEND = 1024;
    public static final int O_CLOEXEC = 524288;
    public static final int O_CREAT = 64;
    public static final int O_DSYNC = 4096;
    public static final int O_EXCL = 128;
    public static final int O_NOCTTY = 256;
    public static final int O_NOFOLLOW = 131072;
    public static final int O_NONBLOCK = 2048;
    public static final int O_RDONLY = 0;
    public static final int O_RDWR = 2;
    public static final int O_SYNC = 1052672;
    public static final int O_TRUNC = 512;
    public static final int O_WRONLY = 1;
    public static final int PACKET_IGNORE_OUTGOING = 23;
    public static final int POLLERR = 8;
    public static final int POLLHUP = 16;
    public static final int POLLIN = 1;
    public static final int POLLNVAL = 32;
    public static final int POLLOUT = 4;
    public static final int POLLPRI = 2;
    public static final int POLLRDBAND = 128;
    public static final int POLLRDNORM = 64;
    public static final int POLLWRBAND = 512;
    public static final int POLLWRNORM = 256;
    public static final int PROT_EXEC = 4;
    public static final int PROT_NONE = 0;
    public static final int PROT_READ = 1;
    public static final int PROT_WRITE = 2;
    public static final int PR_GET_DUMPABLE = 3;
    public static final int PR_SET_DUMPABLE = 4;
    public static final int PR_SET_NO_NEW_PRIVS = 38;
    public static final int RTMGRP_NEIGH = 4;
    public static final int RT_SCOPE_HOST = 254;
    public static final int RT_SCOPE_LINK = 253;
    public static final int RT_SCOPE_NOWHERE = 255;
    public static final int RT_SCOPE_SITE = 200;
    public static final int RT_SCOPE_UNIVERSE = 0;
    public static final int R_OK = 4;
    public static final int SEEK_CUR = 1;
    public static final int SEEK_END = 2;
    public static final int SEEK_SET = 0;
    public static final int SHUT_RD = 0;
    public static final int SHUT_RDWR = 2;
    public static final int SHUT_WR = 1;
    public static final int SIGABRT = 6;
    public static final int SIGALRM = 14;
    public static final int SIGBUS = 7;
    public static final int SIGCHLD = 17;
    public static final int SIGCONT = 18;
    public static final int SIGFPE = 8;
    public static final int SIGHUP = 1;
    public static final int SIGILL = 4;
    public static final int SIGINT = 2;
    public static final int SIGIO = 29;
    public static final int SIGKILL = 9;
    public static final int SIGPIPE = 13;
    public static final int SIGPROF = 27;
    public static final int SIGPWR = 30;
    public static final int SIGQUIT = 3;
    public static final int SIGRTMAX = 64;
    public static final int SIGRTMIN = 34;
    public static final int SIGSEGV = 11;
    public static final int SIGSTKFLT = 16;
    public static final int SIGSTOP = 19;
    public static final int SIGSYS = 31;
    public static final int SIGTERM = 15;
    public static final int SIGTRAP = 5;
    public static final int SIGTSTP = 20;
    public static final int SIGTTIN = 21;
    public static final int SIGTTOU = 22;
    public static final int SIGURG = 23;
    public static final int SIGUSR1 = 10;
    public static final int SIGUSR2 = 12;
    public static final int SIGVTALRM = 26;
    public static final int SIGWINCH = 28;
    public static final int SIGXCPU = 24;
    public static final int SIGXFSZ = 25;
    public static final int SIOCGIFADDR = 35093;
    public static final int SIOCGIFBRDADDR = 35097;
    public static final int SIOCGIFDSTADDR = 35095;
    public static final int SIOCGIFNETMASK = 35099;
    public static final int SOCK_CLOEXEC = 524288;
    public static final int SOCK_DGRAM = 2;
    public static final int SOCK_NONBLOCK = 2048;
    public static final int SOCK_RAW = 3;
    public static final int SOCK_SEQPACKET = 5;
    public static final int SOCK_STREAM = 1;
    public static final int SOL_PACKET = 263;
    public static final int SOL_SOCKET = 1;
    public static final int SOL_UDP = 17;
    public static final int SO_BINDTODEVICE = 25;
    public static final int SO_BROADCAST = 6;
    public static final int SO_DEBUG = 1;
    public static final int SO_DONTROUTE = 5;
    public static final int SO_ERROR = 4;
    public static final int SO_KEEPALIVE = 9;
    public static final int SO_LINGER = 13;
    public static final int SO_OOBINLINE = 10;
    public static final int SO_PASSCRED = 16;
    public static final int SO_PEERCRED = 17;
    public static final int SO_RCVBUF = 8;
    public static final int SO_RCVLOWAT = 18;
    public static final int SO_RCVTIMEO = 20;
    public static final int SO_REUSEADDR = 2;
    public static final int SO_SNDBUF = 7;
    public static final int SO_SNDLOWAT = 19;
    public static final int SO_SNDTIMEO = 21;
    public static final int SO_TYPE = 3;
    public static final int STDERR_FILENO = 2;
    public static final int STDIN_FILENO = 0;
    public static final int STDOUT_FILENO = 1;
    public static final int ST_MANDLOCK = 64;
    public static final int ST_NOATIME = 1024;
    public static final int ST_NODEV = 4;
    public static final int ST_NODIRATIME = 2048;
    public static final int ST_NOEXEC = 8;
    public static final int ST_NOSUID = 2;
    public static final int ST_RDONLY = 1;
    public static final int ST_RELATIME = 4096;
    public static final int ST_SYNCHRONOUS = 16;
    public static final int S_IFBLK = 24576;
    public static final int S_IFCHR = 8192;
    public static final int S_IFDIR = 16384;
    public static final int S_IFIFO = 4096;
    public static final int S_IFLNK = 40960;
    public static final int S_IFMT = 61440;
    public static final int S_IFREG = 32768;
    public static final int S_IFSOCK = 49152;
    public static final int S_IRGRP = 32;
    public static final int S_IROTH = 4;
    public static final int S_IRUSR = 256;
    public static final int S_IRWXG = 56;
    public static final int S_IRWXO = 7;
    public static final int S_IRWXU = 448;
    public static final int S_ISGID = 1024;
    public static final int S_ISUID = 2048;
    public static final int S_ISVTX = 512;
    public static final int S_IWGRP = 16;
    public static final int S_IWOTH = 2;
    public static final int S_IWUSR = 128;
    public static final int S_IXGRP = 8;
    public static final int S_IXOTH = 1;
    public static final int S_IXUSR = 64;
    public static final int TCP_NODELAY = 1;
    public static final int TCP_USER_TIMEOUT = 18;
    public static final int UDP_GRO = 104;
    public static final int UDP_SEGMENT = 103;
    public static final int VMADDR_CID_ANY = -1;
    public static final int VMADDR_CID_HOST = 2;
    public static final int VMADDR_CID_LOCAL = 1;
    public static final int VMADDR_PORT_ANY = -1;
    public static final int WCONTINUED = 8;
    public static final int WEXITED = 4;
    public static final int WNOHANG = 1;
    public static final int WNOWAIT = 16777216;
    public static final int WSTOPPED = 2;
    public static final int WUNTRACED = 2;
    public static final int W_OK = 2;
    public static final int X_OK = 1;
    public static final int _SC_2_CHAR_TERM = 95;
    public static final int _SC_2_C_BIND = 47;
    public static final int _SC_2_C_DEV = 48;
    public static final int _SC_2_C_VERSION = 96;
    public static final int _SC_2_FORT_DEV = 49;
    public static final int _SC_2_FORT_RUN = 50;
    public static final int _SC_2_LOCALEDEF = 52;
    public static final int _SC_2_SW_DEV = 51;
    public static final int _SC_2_UPE = 97;
    public static final int _SC_2_VERSION = 46;
    public static final int _SC_AIO_LISTIO_MAX = 23;
    public static final int _SC_AIO_MAX = 24;
    public static final int _SC_AIO_PRIO_DELTA_MAX = 25;
    public static final int _SC_ARG_MAX = 0;
    public static final int _SC_ASYNCHRONOUS_IO = 12;
    public static final int _SC_ATEXIT_MAX = 87;
    public static final int _SC_AVPHYS_PAGES = 86;
    public static final int _SC_BC_BASE_MAX = 36;
    public static final int _SC_BC_DIM_MAX = 37;
    public static final int _SC_BC_SCALE_MAX = 38;
    public static final int _SC_BC_STRING_MAX = 39;
    public static final int _SC_CHILD_MAX = 1;
    public static final int _SC_CLK_TCK = 2;
    public static final int _SC_COLL_WEIGHTS_MAX = 40;
    public static final int _SC_DELAYTIMER_MAX = 26;
    public static final int _SC_EXPR_NEST_MAX = 42;
    public static final int _SC_FSYNC = 15;
    public static final int _SC_GETGR_R_SIZE_MAX = 69;
    public static final int _SC_GETPW_R_SIZE_MAX = 70;
    public static final int _SC_IOV_MAX = 60;
    public static final int _SC_JOB_CONTROL = 7;
    public static final int _SC_LINE_MAX = 43;
    public static final int _SC_LOGIN_NAME_MAX = 71;
    public static final int _SC_MAPPED_FILES = 16;
    public static final int _SC_MEMLOCK = 17;
    public static final int _SC_MEMLOCK_RANGE = 18;
    public static final int _SC_MEMORY_PROTECTION = 19;
    public static final int _SC_MESSAGE_PASSING = 20;
    public static final int _SC_MQ_OPEN_MAX = 27;
    public static final int _SC_MQ_PRIO_MAX = 28;
    public static final int _SC_NGROUPS_MAX = 3;
    public static final int _SC_NPROCESSORS_CONF = 83;
    public static final int _SC_NPROCESSORS_ONLN = 84;
    public static final int _SC_OPEN_MAX = 4;
    public static final int _SC_PAGESIZE = 30;
    public static final int _SC_PAGE_SIZE = 30;
    public static final int _SC_PASS_MAX = 88;
    public static final int _SC_PHYS_PAGES = 85;
    public static final int _SC_PRIORITIZED_IO = 13;
    public static final int _SC_PRIORITY_SCHEDULING = 10;
    public static final int _SC_REALTIME_SIGNALS = 9;
    public static final int _SC_RE_DUP_MAX = 44;
    public static final int _SC_RTSIG_MAX = 31;
    public static final int _SC_SAVED_IDS = 8;
    public static final int _SC_SEMAPHORES = 21;
    public static final int _SC_SEM_NSEMS_MAX = 32;
    public static final int _SC_SEM_VALUE_MAX = 33;
    public static final int _SC_SHARED_MEMORY_OBJECTS = 22;
    public static final int _SC_SIGQUEUE_MAX = 34;
    public static final int _SC_STREAM_MAX = 5;
    public static final int _SC_SYNCHRONIZED_IO = 14;
    public static final int _SC_THREADS = 67;
    public static final int _SC_THREAD_ATTR_STACKADDR = 77;
    public static final int _SC_THREAD_ATTR_STACKSIZE = 78;
    public static final int _SC_THREAD_DESTRUCTOR_ITERATIONS = 73;
    public static final int _SC_THREAD_KEYS_MAX = 74;
    public static final int _SC_THREAD_PRIORITY_SCHEDULING = 79;
    public static final int _SC_THREAD_PRIO_INHERIT = 80;
    public static final int _SC_THREAD_PRIO_PROTECT = 81;
    public static final int _SC_THREAD_SAFE_FUNCTIONS = 68;
    public static final int _SC_THREAD_STACK_MIN = 75;
    public static final int _SC_THREAD_THREADS_MAX = 76;
    public static final int _SC_TIMERS = 11;
    public static final int _SC_TIMER_MAX = 35;
    public static final int _SC_TTY_NAME_MAX = 72;
    public static final int _SC_TZNAME_MAX = 6;
    public static final int _SC_VERSION = 29;
    public static final int _SC_XBS5_ILP32_OFF32 = 125;
    public static final int _SC_XBS5_ILP32_OFFBIG = 126;
    public static final int _SC_XBS5_LP64_OFF64 = 127;
    public static final int _SC_XBS5_LPBIG_OFFBIG = 128;
    public static final int _SC_XOPEN_CRYPT = 92;
    public static final int _SC_XOPEN_ENH_I18N = 93;
    public static final int _SC_XOPEN_LEGACY = 129;
    public static final int _SC_XOPEN_REALTIME = 130;
    public static final int _SC_XOPEN_REALTIME_THREADS = 131;
    public static final int _SC_XOPEN_SHM = 94;
    public static final int _SC_XOPEN_UNIX = 91;
    public static final int _SC_XOPEN_VERSION = 89;
    public static final int _SC_XOPEN_XCU_VERSION = 90;
    OsConstants() {
    }
    public static boolean S_ISBLK(int p0) {
        return (p0 & S_IFMT) == S_IFBLK;
    }
    public static boolean S_ISCHR(int p0) {
        return (p0 & S_IFMT) == S_IFCHR;
    }
    public static boolean S_ISDIR(int p0) {
        return (p0 & S_IFMT) == S_IFDIR;
    }
    public static boolean S_ISFIFO(int p0) {
        return (p0 & S_IFMT) == S_IFIFO;
    }
    public static boolean S_ISLNK(int p0) {
        return (p0 & S_IFMT) == S_IFLNK;
    }
    public static boolean S_ISREG(int p0) {
        return (p0 & S_IFMT) == S_IFREG;
    }
    public static boolean S_ISSOCK(int p0) {
        return (p0 & S_IFMT) == S_IFSOCK;
    }
    public static boolean WCOREDUMP(int p0) {
        return (p0 & 0x80) != 0;
    }
    public static int WEXITSTATUS(int p0) {
        return (p0 & 0xff00) >> 8;
    }
    public static boolean WIFEXITED(int p0) {
        return WTERMSIG(p0) == 0;
    }
    public static boolean WIFSIGNALED(int p0) {
        return ((byte) ((p0 & 0x7f) + 1) >> 1) > 0;
    }
    public static boolean WIFSTOPPED(int p0) {
        return (p0 & 0xff) == 0x7f;
    }
    public static int WSTOPSIG(int p0) {
        return WEXITSTATUS(p0);
    }
    public static int WTERMSIG(int p0) {
        return p0 & 0x7f;
    }
    public static String errnoName(int p0) {
        return errnoNames().get(p0);
    }
    public static String gaiName(int p0) {
        return gaiNames().get(p0);
    }

    private static java.util.Map<Integer, String> sErrnoNames;
    private static java.util.Map<Integer, String> sGaiNames;

    private static synchronized java.util.Map<Integer, String> errnoNames() {
        if (sErrnoNames == null) {
            sErrnoNames = names("E[A-Z0-9]+");
        }
        return sErrnoNames;
    }

    private static synchronized java.util.Map<Integer, String> gaiNames() {
        if (sGaiNames == null) {
            sGaiNames = names("EAI_[A-Z]+");
        }
        return sGaiNames;
    }

    /** The constants whose names match {@code pattern}, by value; the first name in A-Z wins. */
    private static java.util.Map<Integer, String> names(String pattern) {
        java.util.TreeMap<String, Integer> byName = new java.util.TreeMap<>();
        for (java.lang.reflect.Field f : OsConstants.class.getFields()) {
            if (f.getType() == int.class && f.getName().matches(pattern)) {
                try {
                    byName.put(f.getName(), f.getInt(null));
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            }
        }
        java.util.HashMap<Integer, String> out = new java.util.HashMap<>();
        byName.forEach((name, value) -> out.putIfAbsent(value, name));
        return out;
    }
}
