// Vedi CMakeLists.txt: questa libreria esiste solo per portare libc++_shared.so nell'APK.
#include <string>
extern "C" int rizzo_pii_stl_stub() { return static_cast<int>(std::string("ok").size()); }
