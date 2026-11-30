// Second arm64 library, loaded with dlopen: has its own TLS (dynamic TLS through the guest linker).
#include <string>
thread_local int plugin_tls = 7;
static thread_local std::string plugin_name = "plugin";
extern "C" int plugin_add(int a, int b) { return a + b + plugin_tls++; }
extern "C" const char* plugin_hello() { plugin_name += "!"; return plugin_name.c_str(); }
extern "C" void plugin_throw(int v) { throw v; }
