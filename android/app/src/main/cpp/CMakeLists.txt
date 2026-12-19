# Kite's review translator on Android (0.9.0): Firefox's translation models run on the phone by
# slimt (GPL-2.0-or-later), with CLD2 (Apache-2.0) to tell which language a review is in.
# Both come in as git submodules under android/third_party.
cmake_minimum_required(VERSION 3.22)
project(kitetranslate C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
# Translation is slow unoptimised, so even the debug APK gets -O3 and no debug info.
add_compile_options(-O3 -g0 -ffunction-sections -fdata-sections)

set(TP ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party)

set(BUILD_SHARED OFF CACHE BOOL "" FORCE)
set(BUILD_STATIC ON CACHE BOOL "" FORCE)
set(WITH_TESTS OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
  set(USE_NEON ON CACHE BOOL "" FORCE)
endif()
add_subdirectory(${TP}/slimt slimt EXCLUDE_FROM_ALL)
# slimt finds its own headers from the top-level project's folders; here that's Kite's, so point it at its own.
target_include_directories(slimt-static PUBLIC ${TP}/slimt ${CMAKE_CURRENT_BINARY_DIR}/slimt)

set(CLD2 ${TP}/cld2/internal)
add_library(cld2 STATIC
  ${CLD2}/cldutil.cc ${CLD2}/cldutil_shared.cc ${CLD2}/compact_lang_det.cc
  ${CLD2}/compact_lang_det_hint_code.cc ${CLD2}/compact_lang_det_impl.cc ${CLD2}/debug.cc
  ${CLD2}/fixunicodevalue.cc ${CLD2}/generated_entities.cc ${CLD2}/generated_language.cc
  ${CLD2}/generated_ulscript.cc ${CLD2}/getonescriptspan.cc ${CLD2}/lang_script.cc
  ${CLD2}/offsetmap.cc ${CLD2}/scoreonescriptspan.cc ${CLD2}/tote.cc ${CLD2}/utf8statetable.cc
  ${CLD2}/cld_generated_cjk_uni_prop_80.cc ${CLD2}/cld2_generated_cjk_compatible.cc
  ${CLD2}/cld_generated_cjk_delta_bi_4.cc ${CLD2}/generated_distinct_bi_0.cc
  ${CLD2}/cld2_generated_quadchrome_2.cc ${CLD2}/cld2_generated_deltaoctachrome.cc
  ${CLD2}/cld2_generated_distinctoctachrome.cc ${CLD2}/cld_generated_score_quad_octa_2.cc)
target_include_directories(cld2 PUBLIC ${TP}/cld2/public ${CLD2})
target_compile_options(cld2 PRIVATE -w -Wno-narrowing)

add_library(kitetranslate SHARED kitetranslate.cpp)
target_link_libraries(kitetranslate PRIVATE slimt-static cld2 log)
target_link_options(kitetranslate PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -s)
