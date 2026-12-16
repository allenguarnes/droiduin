// Self-checking test of what a JNI-free C/C++ NDK program needs from the bridge: guest bionic
// through the guest linker, and every group of libc calls the guest forwards to the host.
// Prints "ok <name>" / "FAIL <name>" and exits with the number of failures.
#include <android/api-level.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <malloc.h>
#include <netdb.h>
#include <arpa/inet.h>
#include <pthread.h>
#include <setjmp.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <sys/time.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <fstream>
#include <iostream>
#include <map>
#include <mutex>
#include <sstream>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

static int failures = 0;
#define CHECK(name, cond) \
  do { if (cond) { printf("ok %s\n", name); } else { printf("FAIL %s (line %d, errno %d)\n", name, __LINE__, errno); failures++; } } while (0)

static __thread int c_tls = 5;
thread_local std::string cxx_tls = "main";
struct Counted { static std::atomic<int> dtors; ~Counted() { dtors++; } };
std::atomic<int> Counted::dtors{0};
thread_local Counted counted;

// ---- pthread basics
static pthread_mutex_t mu = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t cv = PTHREAD_COND_INITIALIZER;
static int ready = 0;
static void* waiter(void* arg) {
  c_tls += (int)(long)arg;
  pthread_mutex_lock(&mu);
  while (!ready) pthread_cond_wait(&cv, &mu);
  pthread_mutex_unlock(&mu);
  return (void*)(long)c_tls;
}
static void test_pthread() {
  pthread_t t;
  CHECK("pthread_create", pthread_create(&t, nullptr, waiter, (void*)10) == 0);
  CHECK("pthread_equal(other)", !pthread_equal(t, pthread_self()));
  CHECK("pthread_gettid_np(other)", pthread_gettid_np(t) > 0 && pthread_gettid_np(t) != gettid());
  CHECK("pthread_gettid_np(self)", pthread_gettid_np(pthread_self()) == gettid());
  CHECK("pthread_setname_np", pthread_setname_np(t, "waiter") == 0);
  char name[32] = "";
  CHECK("pthread_getname_np", pthread_getname_np(t, name, sizeof(name)) == 0 && strcmp(name, "waiter") == 0);
  int policy = -1; sched_param sp{};
  CHECK("pthread_getschedparam", pthread_getschedparam(t, &policy, &sp) == 0 && policy == SCHED_OTHER);
  CHECK("pthread_setschedparam", pthread_setschedparam(t, SCHED_OTHER, &sp) == 0);
  clockid_t cid; timespec cts{};
  CHECK("pthread_getcpuclockid", pthread_getcpuclockid(t, &cid) == 0 && clock_gettime(cid, &cts) == 0);
  CHECK("pthread_kill(0)", pthread_kill(t, 0) == 0);
  pthread_mutex_lock(&mu); ready = 1; pthread_cond_broadcast(&cv); pthread_mutex_unlock(&mu);
  void* ret = nullptr;
  CHECK("pthread_join", pthread_join(t, &ret) == 0 && (long)ret == 15);
  CHECK("__thread is per thread", c_tls == 5);
  CHECK("pthread_join(joined) = ESRCH", pthread_join(t, nullptr) == ESRCH);
  CHECK("pthread_kill(joined) = ESRCH", pthread_kill(t, 0) == ESRCH);
}

// ---- attributes: bionic's layout and constants, end to end through pthread_create
static void* report_stack(void* out) {
  pthread_attr_t a;
  int local;
  void* base; size_t size;
  int rc = pthread_getattr_np(pthread_self(), &a);
  pthread_attr_getstack(&a, &base, &size);
  bool inside = rc == 0 && (char*)&local >= (char*)base && (char*)&local < (char*)base + size;
  *(size_t*)out = inside ? size : 0;
  pthread_attr_destroy(&a);
  return nullptr;
}
static void test_attr() {
  pthread_attr_t a;
  CHECK("pthread_attr_init", pthread_attr_init(&a) == 0);
  size_t sz = 0, guard = 0; int v = -1; void* base = (void*)1;
  CHECK("default stacksize", pthread_attr_getstacksize(&a, &sz) == 0 && sz == 1024 * 1024 - 32 * 1024);
  CHECK("default guardsize", pthread_attr_getguardsize(&a, &guard) == 0 && guard == 4096);
  CHECK("default detachstate", pthread_attr_getdetachstate(&a, &v) == 0 && v == PTHREAD_CREATE_JOINABLE);
  CHECK("default inheritsched", pthread_attr_getinheritsched(&a, &v) == 0 && v == PTHREAD_INHERIT_SCHED);
  CHECK("default scope", pthread_attr_getscope(&a, &v) == 0 && v == PTHREAD_SCOPE_SYSTEM);
  CHECK("default schedpolicy", pthread_attr_getschedpolicy(&a, &v) == 0 && v == SCHED_OTHER);
  CHECK("setstacksize too small", pthread_attr_setstacksize(&a, 100) == EINVAL);
  CHECK("setstacksize", pthread_attr_setstacksize(&a, 256 * 1024) == 0);
  CHECK("setguardsize", pthread_attr_setguardsize(&a, 8192) == 0 && pthread_attr_getguardsize(&a, &guard) == 0 && guard == 8192);
  CHECK("setscope(PROCESS) = ENOTSUP", pthread_attr_setscope(&a, PTHREAD_SCOPE_PROCESS) == ENOTSUP);
  CHECK("setinheritsched", pthread_attr_setinheritsched(&a, PTHREAD_EXPLICIT_SCHED) == 0 && pthread_attr_getinheritsched(&a, &v) == 0 && v == PTHREAD_EXPLICIT_SCHED);
  pthread_attr_setinheritsched(&a, PTHREAD_INHERIT_SCHED);
  sched_param sp{}; sp.sched_priority = 3;
  CHECK("setschedparam", pthread_attr_setschedparam(&a, &sp) == 0 && (sp.sched_priority = 0, pthread_attr_getschedparam(&a, &sp) == 0) && sp.sched_priority == 3);
  sp.sched_priority = 0; pthread_attr_setschedparam(&a, &sp);
  CHECK("getstack", pthread_attr_getstack(&a, &base, &sz) == 0 && base == nullptr && sz == 256 * 1024);
  size_t seen = 0; pthread_t t;
  CHECK("create with stacksize", pthread_create(&t, &a, report_stack, &seen) == 0 && pthread_join(t, nullptr) == 0);
  CHECK("pthread_getattr_np: on own guest stack of the asked size", seen >= 256 * 1024 && seen < 512 * 1024);
  // caller-provided stack
  void* stack = nullptr;
  posix_memalign(&stack, 4096, 128 * 1024);
  CHECK("setstack unaligned", pthread_attr_setstack(&a, (char*)stack + 1, 128 * 1024) == EINVAL);
  CHECK("setstack", pthread_attr_setstack(&a, stack, 128 * 1024) == 0);
  seen = 0;
  CHECK("create with own stack", pthread_create(&t, &a, report_stack, &seen) == 0 && pthread_join(t, nullptr) == 0 && seen == 128 * 1024);
  free(stack);
  CHECK("pthread_attr_destroy", pthread_attr_destroy(&a) == 0);
  size_t main_size = 0; report_stack(&main_size);
  CHECK("pthread_getattr_np(main)", main_size > 0);
}

// ---- detach, exit, cleanup handlers, keys
static std::atomic<int> cleanup_ran{0}, key_dtor_ran{0}, detached_done{0};
static pthread_key_t key;
static void cleanup(void* arg) { cleanup_ran += (int)(long)arg; }
static void key_dtor(void* v) { key_dtor_ran += (int)(long)v; errno = 0; /* guest TLS still usable */ }
static void* exiter(void*) {
  pthread_setspecific(key, (void*)100);
  pthread_cleanup_push(cleanup, (void*)1);
  pthread_cleanup_push(cleanup, (void*)10);
  pthread_cleanup_pop(1);          // runs now: +10
  pthread_cleanup_push(cleanup, (void*)1000);
  pthread_cleanup_pop(0);          // not run
  pthread_exit((void*)77);         // runs the outer one: +1
  pthread_cleanup_pop(0);
  return nullptr;
}
static void* detached(void*) { (void)counted; usleep(20000); detached_done = 1; return nullptr; }
static void test_exit_detach_keys() {
  CHECK("pthread_key_create", pthread_key_create(&key, key_dtor) == 0);
  CHECK("pthread_getspecific unset", pthread_getspecific(key) == nullptr);
  CHECK("pthread_setspecific", pthread_setspecific(key, (void*)5) == 0 && pthread_getspecific(key) == (void*)5);
  pthread_t t; void* ret = nullptr;
  pthread_create(&t, nullptr, exiter, nullptr);
  CHECK("pthread_exit value", pthread_join(t, &ret) == 0 && (long)ret == 77);
  CHECK("cleanup handlers", cleanup_ran == 11);
  CHECK("key destructor at thread exit", key_dtor_ran == 100);
  CHECK("key is per thread", pthread_getspecific(key) == (void*)5);
  pthread_setspecific(key, nullptr);
  CHECK("pthread_key_delete", pthread_key_delete(key) == 0);

  pthread_attr_t a; pthread_attr_init(&a); pthread_attr_setdetachstate(&a, PTHREAD_CREATE_DETACHED);
  int before = Counted::dtors;
  pthread_create(&t, &a, detached, nullptr);
  pthread_attr_t got; int state = -1;
  CHECK("getattr_np of detached thread", pthread_getattr_np(t, &got) == 0 && pthread_attr_getdetachstate(&got, &state) == 0 && state == PTHREAD_CREATE_DETACHED);
  CHECK("join detached = EINVAL", pthread_join(t, nullptr) == EINVAL);
  for (int i = 0; i < 200 && (!detached_done || Counted::dtors == before); i++) usleep(5000);
  CHECK("detached thread ran, thread_local destructor ran", detached_done == 1 && Counted::dtors == before + 1);
  pthread_create(&t, nullptr, detached, nullptr);
  CHECK("pthread_detach", pthread_detach(t) == 0);
  CHECK("detach twice = EINVAL", pthread_detach(t) == EINVAL);
  usleep(60000);
  // many short threads: records are released (join) or reaped (detached)
  bool ok = true;
  for (int i = 0; i < 300; i++) {
    ok &= pthread_create(&t, (i & 1) ? &a : nullptr, [](void* p) { return p; }, (void*)(long)i) == 0;
    if (!(i & 1)) { ok &= pthread_join(t, &ret) == 0 && (long)ret == i; }
  }
  CHECK("300 threads", ok);
  pthread_attr_destroy(&a);
}

// ---- signals to a thread
static std::atomic<int> got_signal{0}, got_value{0};
static void on_usr1(int) { got_signal = gettid(); }
static void on_usr2(int, siginfo_t* si, void*) { got_value = si->si_value.sival_int; }
static std::atomic<int> sig_tid{0}; static std::atomic<bool> sig_stop{false};
static void* sig_thread(void*) { sig_tid = gettid(); while (!sig_stop) usleep(1000); return nullptr; }
static void test_signals() {
  signal(SIGUSR1, on_usr1);
  struct sigaction sa{}; sa.sa_sigaction = on_usr2; sa.sa_flags = SA_SIGINFO; sigaction(SIGUSR2, &sa, nullptr);
  pthread_t t; pthread_create(&t, nullptr, sig_thread, nullptr);
  while (!sig_tid) usleep(1000);
  CHECK("pthread_kill", pthread_kill(t, SIGUSR1) == 0);
  for (int i = 0; i < 200 && !got_signal; i++) usleep(5000);
  CHECK("signal delivered to that thread", got_signal == sig_tid);
  sigval v; v.sival_int = 4242;
  CHECK("pthread_sigqueue", pthread_sigqueue(t, SIGUSR2, v) == 0);
  for (int i = 0; i < 200 && !got_value; i++) usleep(5000);
  CHECK("sigqueue value", got_value == 4242);
  sig_stop = true; pthread_join(t, nullptr);
}

// ---- setjmp / longjmp
static jmp_buf jb; static sigjmp_buf sjb;
__attribute__((noinline)) static void jump(int v) { longjmp(jb, v); }
static void test_setjmp() {
  volatile int n = 0;
  int r = setjmp(jb);
  if (r == 0) { n = 1; jump(42); }
  CHECK("setjmp/longjmp", r == 42 && n == 1);
  r = sigsetjmp(sjb, 1);
  if (r == 0) siglongjmp(sjb, 7);
  CHECK("sigsetjmp/siglongjmp", r == 7);
  r = _setjmp(jb);
  if (r == 0) _longjmp(jb, 0);
  CHECK("_setjmp/_longjmp(0) returns 1", r == 1);
}

// ---- malloc family
static void test_malloc() {
  void* p = malloc(1 << 20); memset(p, 0x5a, 1 << 20);
  CHECK("malloc/usable_size", p && malloc_usable_size(p) >= (1 << 20));
  p = realloc(p, 2 << 20); CHECK("realloc keeps data", p && ((unsigned char*)p)[(1 << 20) - 1] == 0x5a);
  free(p);
  int* z = (int*)calloc(1000, sizeof(int)); CHECK("calloc zeroed", z && z[999] == 0); free(z);
  void* q = nullptr;
  CHECK("posix_memalign", posix_memalign(&q, 4096, 100) == 0 && ((uintptr_t)q & 4095) == 0); free(q);
  CHECK("posix_memalign bad alignment", posix_memalign(&q, 3, 100) == EINVAL);
  q = memalign(64, 1000); CHECK("memalign", q && ((uintptr_t)q & 63) == 0); free(q);
  q = aligned_alloc(64, 128); CHECK("aligned_alloc", q && ((uintptr_t)q & 63) == 0); free(q);
  errno = 0; CHECK("aligned_alloc(size not multiple) = EINVAL", aligned_alloc(64, 100) == nullptr && errno == EINVAL);
  q = reallocarray(nullptr, 10, 10); CHECK("reallocarray", q != nullptr); free(q);
  errno = 0; CHECK("reallocarray overflow = ENOMEM", reallocarray(nullptr, SIZE_MAX, 16) == nullptr && errno == ENOMEM);
  // volatile: keep the compiler from folding the allocations away
  volatile size_t huge = SIZE_MAX / 2; void* volatile hp;
  errno = 0; hp = malloc(huge); CHECK("malloc(huge) = ENOMEM", hp == nullptr && errno == ENOMEM);
  struct mallinfo before = mallinfo();
  void* volatile keep = malloc(3 << 20); memset(keep, 1, 3 << 20);
  struct mallinfo mi = mallinfo();
  CHECK("mallinfo", (mi.uordblks + mi.hblkhd) - (before.uordblks + before.hblkhd) >= (3u << 20));
  free(keep);
  CHECK("mallopt(M_PURGE)", mallopt(M_PURGE, 0) == 1);
  char* buf = nullptr; size_t len = 0; FILE* ms = open_memstream(&buf, &len);
  FILE* tf = tmpfile();
  CHECK("malloc_info", malloc_info(0, tf) == 0 && ftell(tf) >= 0);
  fclose(tf); fclose(ms); free(buf);
}

// ---- time, env
static void test_time_env() {
  timespec ts{}; CHECK("clock_gettime(REALTIME)", clock_gettime(CLOCK_REALTIME, &ts) == 0 && ts.tv_sec > 1700000000);
  timespec m1{}, m2{}; clock_gettime(CLOCK_MONOTONIC, &m1); usleep(2000); clock_gettime(CLOCK_MONOTONIC, &m2);
  CHECK("clock_gettime(MONOTONIC) advances", (m2.tv_sec - m1.tv_sec) * 1000000000L + (m2.tv_nsec - m1.tv_nsec) >= 2000000);
  errno = 0; CHECK("clock_gettime(bad) = EINVAL in guest errno", clock_gettime(12345, &ts) == -1 && errno == EINVAL);
  CHECK("clock_getres", clock_getres(CLOCK_MONOTONIC, &ts) == 0 && ts.tv_nsec > 0);
  timeval tv{}; CHECK("gettimeofday", gettimeofday(&tv, nullptr) == 0 && tv.tv_sec > 1700000000);
  time_t now = time(nullptr), now2 = 0; time(&now2);
  CHECK("time", now > 1700000000 && now2 >= now);
  struct tm tmv{}; gmtime_r(&now, &tmv); char tb[64]; strftime(tb, sizeof(tb), "%Y", &tmv);
  CHECK("gmtime_r/strftime", atoi(tb) >= 2024);
  setenv("BR1_TEST", "value", 1);
  CHECK("setenv/getenv", getenv("BR1_TEST") && strcmp(getenv("BR1_TEST"), "value") == 0);
  CHECK("getenv from host environment", getenv("BR1_FROM_HOST") && strcmp(getenv("BR1_FROM_HOST"), "yes") == 0);
  auto c1 = std::chrono::steady_clock::now(); std::this_thread::sleep_for(std::chrono::milliseconds(3));
  CHECK("std::chrono", std::chrono::steady_clock::now() - c1 >= std::chrono::milliseconds(3));
}

// ---- file I/O
static void test_files() {
  const char* path = "br1_test_file.txt";
  FILE* f = fopen(path, "w"); CHECK("fopen(w)", f != nullptr);
  fprintf(f, "line %d\n%s\n", 1, "second"); CHECK("fclose", fclose(f) == 0);
  struct stat st{}; CHECK("stat", stat(path, &st) == 0 && st.st_size == 14 && S_ISREG(st.st_mode));
  f = fopen(path, "r"); char line[64]; int n = 0;
  CHECK("fgets/fscanf", fgets(line, sizeof(line), f) && sscanf(line, "line %d", &n) == 1 && n == 1 && fgets(line, sizeof(line), f) && strcmp(line, "second\n") == 0);
  fclose(f);
  int fd = open(path, O_RDWR | O_APPEND); CHECK("open/write", fd >= 0 && write(fd, "x", 1) == 1);
  char b[4] = {}; CHECK("pread", pread(fd, b, 4, 0) == 4 && memcmp(b, "line", 4) == 0); close(fd);
  { std::ofstream o(path); o << "cxx " << 3.5 << ' ' << std::hex << 255; }
  std::ifstream i(path); std::string w; double d = 0; std::string h; i >> w >> d >> h;
  CHECK("fstream", w == "cxx" && d == 3.5 && h == "ff");
  errno = 0; CHECK("open(missing) = ENOENT", open("/nonexistent/x", O_RDONLY) == -1 && errno == ENOENT);
  CHECK("strerror", strcmp(strerror(ENOENT), "No such file or directory") == 0);
  CHECK("unlink", unlink(path) == 0);
  char pb[64]; snprintf(pb, sizeof(pb), "%5.2f|%-4d|%x|%s|%Lf", 3.14159, 7, 255, "s", (long double)1.5);
  CHECK("snprintf (incl. long double)", strcmp(pb, " 3.14|7   |ff|s|1.500000") == 0);
}

// ---- C++
struct Base { virtual ~Base() {} virtual int f() { return 1; } };
struct Derived : Base { int f() override { return 2; } };
static void test_cxx(void* plugin) {
  std::ostringstream os; os << "x=" << 42 << " pi=" << 3.25 << " " << std::string("str");
  CHECK("ostringstream", os.str() == "x=42 pi=3.25 str");
  std::cout << "iostream line" << std::endl;
  bool caught = false;
  try { throw std::runtime_error("boom"); } catch (const std::exception& e) { caught = strcmp(e.what(), "boom") == 0; }
  CHECK("exception", caught);
  caught = false;
  try { std::vector<int> v; v.at(3) = 1; } catch (const std::out_of_range&) { caught = true; }
  CHECK("exception thrown inside libc++_shared", caught);
  auto thrower = (void (*)(int))dlsym(plugin, "plugin_throw"); int got = 0;
  try { thrower(31); } catch (int v) { got = v; }
  CHECK("exception across dlopen'ed library", got == 31);
  Base* b = new Derived; CHECK("virtual/dynamic_cast", b->f() == 2 && dynamic_cast<Derived*>(b) != nullptr); delete b;
  std::mutex m; std::condition_variable c; int turn = 0; long sum = 0; std::vector<std::thread> ts;
  for (int i = 0; i < 8; i++) ts.emplace_back([&, i] {
    cxx_tls = "worker" + std::to_string(i);
    for (int k = 0; k < 10000; k++) { std::lock_guard<std::mutex> g(m); sum += k; }
    std::unique_lock<std::mutex> l(m); c.wait(l, [&] { return turn == i; }); turn++; c.notify_all();
    if (cxx_tls != "worker" + std::to_string(i)) sum = -1;
  });
  for (auto& t : ts) t.join();
  CHECK("std::thread/mutex/condition_variable", sum == 8L * 49995000 && turn == 8);
  CHECK("thread_local std::string", cxx_tls == "main");
  std::atomic<long> a{0}; std::vector<std::thread> at;
  for (int i = 0; i < 4; i++) at.emplace_back([&] { for (int k = 0; k < 100000; k++) a++; });
  for (auto& t : at) t.join();
  CHECK("std::atomic", a == 400000);
  std::map<std::string, int> mp{{"a", 1}, {"b", 2}}; CHECK("std::map", mp["b"] == 2 && mp.size() == 2);
  std::once_flag once; int onced = 0; std::call_once(once, [&] { onced++; }); std::call_once(once, [&] { onced++; });
  CHECK("call_once", onced == 1);
}

// ---- dlopen
static void* test_dlopen() {
  void* h = dlopen("libndkplugin.so", RTLD_NOW);
  CHECK("dlopen", h != nullptr);
  if (!h) { printf("  dlerror: %s\n", dlerror()); return nullptr; }
  auto add = (int (*)(int, int))dlsym(h, "plugin_add");
  CHECK("dlsym + call", add && add(1, 2) == 10 && add(1, 2) == 11);
  int in_thread = 0; std::thread([&] { in_thread = add(1, 2); }).join();
  CHECK("dlopen'ed library TLS is per thread", in_thread == 10);
  auto hello = (const char* (*)())dlsym(h, "plugin_hello");
  CHECK("thread_local with destructor in library", hello && strcmp(hello(), "plugin!") == 0);
  CHECK("dlsym(missing) sets dlerror", dlsym(h, "nope") == nullptr && dlerror() != nullptr);
  CHECK("dlopen(missing)", dlopen("libnope.so", RTLD_NOW) == nullptr && strstr(dlerror(), "libnope.so") != nullptr);
  Dl_info info{}; CHECK("dladdr", dladdr((void*)add, &info) && strstr(info.dli_fname, "libndkplugin.so") && strcmp(info.dli_sname, "plugin_add") == 0);
  void* m = dlopen("libm.so", RTLD_NOW); auto cosp = m ? (double (*)(double))dlsym(m, "cos") : nullptr;
  CHECK("dlopen(libm) cos", cosp && cosp(0.0) == 1.0);
  return h;
}

// ---- name resolution (no network: numeric and /etc/hosts only)
static void test_netdb() {
  addrinfo hints{}; hints.ai_family = AF_INET; hints.ai_socktype = SOCK_STREAM; hints.ai_flags = AI_NUMERICHOST | AI_NUMERICSERV;
  addrinfo* res = nullptr;
  int rc = getaddrinfo("127.0.0.1", "8080", &hints, &res);
  CHECK("getaddrinfo numeric", rc == 0 && res && res->ai_family == AF_INET && res->ai_socktype == SOCK_STREAM && res->ai_addrlen == sizeof(sockaddr_in) && res->ai_next == nullptr);
  if (rc == 0) {
    auto* sin = (sockaddr_in*)res->ai_addr;
    CHECK("addrinfo.ai_addr (bionic field order)", sin->sin_family == AF_INET && ntohs(sin->sin_port) == 8080 && ntohl(sin->sin_addr.s_addr) == 0x7f000001);
    char host[64], serv[16];
    CHECK("getnameinfo numeric", getnameinfo(res->ai_addr, res->ai_addrlen, host, sizeof(host), serv, sizeof(serv), NI_NUMERICHOST | NI_NUMERICSERV) == 0 && strcmp(host, "127.0.0.1") == 0 && strcmp(serv, "8080") == 0);
    freeaddrinfo(res);
  }
  hints.ai_family = AF_UNSPEC; hints.ai_flags = AI_NUMERICHOST | AI_PASSIVE; res = nullptr;
  rc = getaddrinfo(nullptr, "80", &hints, &res); int n = 0; for (addrinfo* p = res; p; p = p->ai_next) n++;
  CHECK("getaddrinfo passive list", rc == 0 && n >= 1); if (res) freeaddrinfo(res);
  hints.ai_flags = AI_NUMERICHOST; res = nullptr;
  rc = getaddrinfo("not.a.number", nullptr, &hints, &res);
  CHECK("getaddrinfo failure = EAI_NONAME", rc == EAI_NONAME);
  CHECK("gai_strerror", strstr(gai_strerror(EAI_NONAME), "not known") != nullptr);
  hints = {}; hints.ai_flags = AI_CANONNAME; res = nullptr;
  rc = getaddrinfo("localhost", nullptr, &hints, &res);
  CHECK("getaddrinfo(localhost, AI_CANONNAME)", rc == 0 && res && res->ai_canonname && strstr(res->ai_canonname, "localhost") && res->ai_addr);
  if (res) freeaddrinfo(res);
  hostent* he = gethostbyname("localhost");
  CHECK("gethostbyname", he && he->h_addrtype == AF_INET && he->h_length == 4 && he->h_addr_list[0]);
  in_addr lo; lo.s_addr = htonl(0x7f000001); he = gethostbyaddr(&lo, sizeof(lo), AF_INET);
  CHECK("gethostbyaddr", he && he->h_name && he->h_name[0]);
}

// ---- system properties
static void test_props() {
  char v[PROP_VALUE_MAX] = "x";
  CHECK("__system_property_get(sdk)", __system_property_get("ro.build.version.sdk", v) == 2 && strcmp(v, "37") == 0);
  CHECK("android_get_device_api_level", android_get_device_api_level() == 37);
  CHECK("__system_property_get(missing)", __system_property_get("br1.missing", v) == 0 && v[0] == 0);
  CHECK("__system_property_set", __system_property_set("br1.test", "hello") == 0 && __system_property_get("br1.test", v) == 5 && strcmp(v, "hello") == 0);
  CHECK("set read-only again fails", __system_property_set("ro.build.version.sdk", "1") != 0);
  const prop_info* pi = __system_property_find("br1.test");
  CHECK("__system_property_find", pi != nullptr && __system_property_find("br1.missing") == nullptr);
  struct Seen { std::string name, value; uint32_t serial; } seen;
  __system_property_read_callback(pi, [](void* c, const char* n, const char* val, uint32_t s) { auto* se = (Seen*)c; se->name = n; se->value = val; se->serial = s; }, &seen);
  CHECK("__system_property_read_callback", seen.name == "br1.test" && seen.value == "hello");
  int count = 0; __system_property_foreach([](const prop_info*, void* c) { ++*(int*)c; }, &count);
  CHECK("__system_property_foreach", count >= 2);
  std::thread setter([] { usleep(20000); __system_property_set("br1.test", "changed"); });
  uint32_t new_serial = 0; timespec to{2, 0};
  CHECK("__system_property_wait", __system_property_wait(pi, seen.serial, &new_serial, &to) && new_serial != seen.serial);
  setter.join();
  to = {0, 10000000};
  CHECK("__system_property_wait timeout", !__system_property_wait(pi, new_serial, &new_serial, &to));
  // prop_info as bionic lays it out (u32 serial, char value[92], name), which some libraries
  // read themselves: the value's length in the serial's top byte, its lowest bit clear.
  auto raw_is = [](const char* name, const char* value) {
    const char* p = (const char*)__system_property_find(name);
    return p != nullptr && *(const uint32_t*)p >> 24 == strlen(value) && (*(const uint32_t*)p & 1) == 0 &&
           strcmp(p + 4, value) == 0 && strcmp(p + 96, name) == 0;
  };
  CHECK("prop_info layout", raw_is("ro.build.version.sdk", "37"));
  CHECK("prop_info layout after a set", raw_is("br1.test", "changed"));
  CHECK("prop_info layout, long name", __system_property_set("br1.a.name.of.24.letters", "v") == 0 && raw_is("br1.a.name.of.24.letters", "v"));
  std::string big(200, 'x');
  CHECK("set a long read-only value", __system_property_set("ro.br1.long", big.c_str()) == 0);
  const char* lp = (const char*)__system_property_find("ro.br1.long");
  CHECK("prop_info layout, long value", (*(const uint32_t*)lp & 0x10001) == 0x10000 && big == lp + *(const uint32_t*)(lp + 60));
  __system_property_read_callback((const prop_info*)lp, [](void* c, const char*, const char* val, uint32_t) { *(std::string*)c = val; }, &seen.value);
  CHECK("long value through the callback", seen.value == big);
}

// ---- fork
static void test_fork() {
  fflush(stdout);
  pid_t parent = getpid();
  pid_t pid = fork();
  if (pid == 0) {
    bool ok = getpid() != parent && gettid() == getpid() && pthread_gettid_np(pthread_self()) == getpid() && getppid() == parent;
    pthread_t t; void* r = nullptr;
    ok = ok && pthread_create(&t, nullptr, [](void*) { return (void*)9L; }, nullptr) == 0 && pthread_join(t, &r) == 0 && (long)r == 9;
    _exit(ok ? 33 : 1);
  }
  int status = 0;
  CHECK("fork + waitpid, child sees its own pid/tid and can start threads", pid > 0 && waitpid(pid, &status, 0) == pid && WIFEXITED(status) && WEXITSTATUS(status) == 33);
  CHECK("parent pid unchanged", getpid() == parent && gettid() == parent);
}

static void at_exit_fn() { printf("atexit handler ran\n"); }
struct Global { Global() { v = 123; } ~Global() { printf("global destructor ran\n"); } int v; } global;

int main(int argc, char** argv) {
  setvbuf(stdout, nullptr, _IOLBF, 0);
  printf("ndktest: argc=%d api=%d pid=%d\n", argc, android_get_device_api_level(), getpid());
  CHECK("global constructor", global.v == 123);
  CHECK("argv", argc == 3 && strcmp(argv[1], "one") == 0 && strcmp(argv[2], "two") == 0);
  CHECK("gettid == getpid on main", gettid() == getpid());
  atexit(at_exit_fn);
  test_pthread();
  test_attr();
  test_exit_detach_keys();
  test_signals();
  test_setjmp();
  test_malloc();
  test_time_env();
  test_files();
  void* plugin = test_dlopen();
  if (plugin) test_cxx(plugin);
  test_netdb();
  test_props();
  test_fork();
  printf("ndktest: %d failure(s)\n", failures);
  return failures;
}
