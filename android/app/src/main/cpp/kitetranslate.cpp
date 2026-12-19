// The JNI side of FirefoxTranslate.kt: language detection (CLD2) and translation (slimt).
// Text goes in and out as UTF-8 byte arrays, so emoji in reviews survive the trip.
#include <jni.h>
#include <android/log.h>

#include <memory>
#include <string>
#include <vector>

#include "compact_lang_det.h"
#include "lang_script.h"
#include "slimt/slimt.hh"

namespace {

std::string bytes(JNIEnv *env, jbyteArray a) {
  if (a == nullptr) return {};
  jsize n = env->GetArrayLength(a);
  std::string s(static_cast<size_t>(n), '\0');
  if (n > 0) env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte *>(s.data()));
  return s;
}

std::string text(JNIEnv *env, jstring s) {
  const char *c = env->GetStringUTFChars(s, nullptr);
  std::string r(c);
  env->ReleaseStringUTFChars(s, c);
  return r;
}

jbyteArray toBytes(JNIEnv *env, const std::string &s) {
  jbyteArray a = env->NewByteArray(static_cast<jsize>(s.size()));
  env->SetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte *>(s.data()));
  return a;
}

std::vector<std::string> sources(JNIEnv *env, jobjectArray texts) {
  std::vector<std::string> out;
  jsize n = env->GetArrayLength(texts);
  for (jsize i = 0; i < n; ++i) {
    auto a = static_cast<jbyteArray>(env->GetObjectArrayElement(texts, i));
    out.push_back(bytes(env, a));
    env->DeleteLocalRef(a);
  }
  return out;
}

jobjectArray results(JNIEnv *env, const std::vector<slimt::Response> &rs) {
  jclass cls = env->FindClass("[B");
  jobjectArray out = env->NewObjectArray(static_cast<jsize>(rs.size()), cls, nullptr);
  for (size_t i = 0; i < rs.size(); ++i) {
    jbyteArray a = toBytes(env, rs[i].target.text);
    env->SetObjectArrayElement(out, static_cast<jsize>(i), a);
    env->DeleteLocalRef(a);
  }
  return out;
}

struct Loaded {
  std::shared_ptr<slimt::Model> model;
};

slimt::Blocking &service() {
  static slimt::Blocking s{slimt::Config{}};
  return s;
}

void fail(JNIEnv *env, const char *what) {
  __android_log_print(ANDROID_LOG_WARN, "KiteTrace", "translator: %s", what);
  jclass e = env->FindClass("java/lang/IllegalStateException");
  env->ThrowNew(e, what);
}

}  // namespace

extern "C" {

// "es", or "" when CLD2 isn't sure. Codes are CLD2's own ("iw" for Hebrew, "zh-Hant").
JNIEXPORT jstring JNICALL Java_app_kite_FirefoxTranslate_detect(JNIEnv *env, jobject, jbyteArray utf8) {
  std::string s = bytes(env, utf8);
  bool reliable = false;
  CLD2::Language lang = CLD2::DetectLanguage(s.data(), static_cast<int>(s.size()), true, &reliable);
  if (!reliable || lang == CLD2::UNKNOWN_LANGUAGE) return env->NewStringUTF("");
  return env->NewStringUTF(CLD2::LanguageCode(lang));
}

JNIEXPORT jlong JNICALL Java_app_kite_FirefoxTranslate_load(JNIEnv *env, jobject, jstring model, jstring vocab,
                                                            jstring targetVocab, jstring shortlist, jint encoder,
                                                            jint decoder) {
  try {
    slimt::Model::Config config;
    config.encoder_layers = static_cast<size_t>(encoder);
    config.decoder_layers = static_cast<size_t>(decoder);
    slimt::Package<std::string> package{
        .model = text(env, model),
        .vocabulary = text(env, vocab),
        .target_vocabulary = text(env, targetVocab),
        .shortlist = text(env, shortlist),
        .ssplit = "",
    };
    auto *loaded = new Loaded{std::make_shared<slimt::Model>(config, package)};
    return reinterpret_cast<jlong>(loaded);
  } catch (const std::exception &e) {
    fail(env, e.what());
    return 0;
  }
}

JNIEXPORT void JNICALL Java_app_kite_FirefoxTranslate_free(JNIEnv *, jobject, jlong handle) {
  delete reinterpret_cast<Loaded *>(handle);
}

JNIEXPORT jobjectArray JNICALL Java_app_kite_FirefoxTranslate_translate(JNIEnv *env, jobject, jlong handle,
                                                                        jobjectArray texts) {
  try {
    auto *m = reinterpret_cast<Loaded *>(handle);
    slimt::Options options;
    return results(env, service().translate(m->model, sources(env, texts), options));
  } catch (const std::exception &e) {
    fail(env, e.what());
    return nullptr;
  }
}

JNIEXPORT jobjectArray JNICALL Java_app_kite_FirefoxTranslate_pivot(JNIEnv *env, jobject, jlong first, jlong second,
                                                                    jobjectArray texts) {
  try {
    auto *a = reinterpret_cast<Loaded *>(first);
    auto *b = reinterpret_cast<Loaded *>(second);
    slimt::Options options;
    return results(env, service().pivot(a->model, b->model, sources(env, texts), options));
  } catch (const std::exception &e) {
    fail(env, e.what());
    return nullptr;
  }
}

}  // extern "C"
