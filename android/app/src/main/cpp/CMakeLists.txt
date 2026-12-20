# Libreria vuota: serve solo a far impacchettare libc++_shared.so (ANDROID_STL=c++_shared),
# richiesta da libdjl_tokenizer.so (tokenizer di Hugging Face via DJL) ma non inclusa nel suo AAR.
cmake_minimum_required(VERSION 3.22.1)
project(stlstub CXX)
add_library(stlstub SHARED stl_stub.cpp)
