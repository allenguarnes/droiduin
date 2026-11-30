// Thread-record lifetime stress: many short joinable and detached threads created from several
// threads at once, each using errno, TLS, a pthread key destructor and a thread_local destructor
// (which run during host thread exit, after the record's exit hook may already have run).
#include <errno.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#include <atomic>
#include <string>
#include <thread>
#include <vector>
static std::atomic<long> body{0}, key_dtors{0}, tl_dtors{0}, bad{0};
static pthread_key_t key;
struct Tl { std::string s = "x"; ~Tl() { errno = 5; if (errno != 5 || gettid() <= 0) bad++; tl_dtors++; } };
static thread_local Tl tl;
static void key_dtor(void* v) { errno = 7; if (errno != 7 || v != (void*)1) bad++; if (strerror(ENOENT)[0] != 'N') bad++; key_dtors++; }
static void* worker(void* arg) {
  tl.s += "y"; pthread_setspecific(key, (void*)1);
  errno = (int)(long)arg; if (errno != (int)(long)arg) bad++;
  if (pthread_gettid_np(pthread_self()) != gettid()) bad++;
  body++; return arg;
}
int main(int argc, char** argv) {
  int rounds = argc > 1 ? atoi(argv[1]) : 500;
  pthread_key_create(&key, key_dtor);
  std::vector<std::thread> creators;
  for (int c = 0; c < 4; c++) creators.emplace_back([=] {
    pthread_attr_t det; pthread_attr_init(&det); pthread_attr_setdetachstate(&det, PTHREAD_CREATE_DETACHED);
    for (int i = 1; i <= rounds; i++) {
      pthread_t t; void* r = nullptr;
      if (pthread_create(&t, nullptr, worker, (void*)(long)i) != 0 || pthread_join(t, &r) != 0 || (long)r != i) bad++;
      if (pthread_create(&t, &det, worker, (void*)(long)i) != 0) bad++;
      if (pthread_create(&t, nullptr, worker, (void*)(long)i) != 0 || pthread_detach(t) != 0) bad++;
    }
  });
  for (auto& t : creators) t.join();
  long want = 4L * rounds * 3;
  for (int i = 0; i < 2000 && (key_dtors < want || tl_dtors < want); i++) usleep(1000);
  FILE* st = fopen("/proc/self/status", "r"); char line[128];
  while (st && fgets(line, sizeof(line), st)) if (!strncmp(line, "VmRSS", 5) || !strncmp(line, "Threads", 7)) fputs(line, stdout);
  if (st) fclose(st);
  printf("threads=%ld body=%ld key_dtors=%ld tl_dtors=%ld bad=%ld\n", want, body.load(), key_dtors.load(), tl_dtors.load(), bad.load());
  return !(body == want && key_dtors == want && tl_dtors == want && bad == 0);
}
