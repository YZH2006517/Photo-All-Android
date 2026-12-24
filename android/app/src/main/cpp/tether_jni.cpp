// Merged JNI bridge for org.photoall.tether.engine.TetherNative:
// Shares Photo All's single filmengine_core (Vulkan compute) + LibRaw 0.23 inside libfilmjni.so,
// with zero-duplicate-Bitmap rotation (copyResultRotated) and immediate native buffer release for 45-61MP RAWs.
#include <android/asset_manager_jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <jni.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <new>
#include <string>
#include <vector>

#include "film_engine.h"
#include "tether_raw.h"
#include "tiff16.h"

namespace {

struct TetherEngine
{
  std::unique_ptr<film::FilmEngine> engine;
  film::DevelopResult last;
  std::mutex mutex;
};

struct TetherRaw
{
  camraw::DecodedRaw decoded;
  std::mutex mutex;
};

void throw_java(JNIEnv *env, const std::string &message)
{
  if(env->ExceptionCheck()) return;
  env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message.c_str());
}

#define TETHER_JNI_TRY try {
#define TETHER_JNI_CATCH(env)                                                                             \
  }                                                                                                       \
  catch(const std::bad_alloc &) { throw_java(env, "内存不足"); }                                          \
  catch(const std::exception &e) { throw_java(env, e.what()); }                                           \
  catch(...) { throw_java(env, "native error"); }

std::string str(JNIEnv *env, jstring s)
{
  const char *chars = env->GetStringUTFChars(s, nullptr);
  std::string out = chars;
  env->ReleaseStringUTFChars(s, chars);
  return out;
}

bool tether_read_asset(AAssetManager *assets, const char *path, std::vector<uint8_t> &bytes)
{
  AAsset *asset = AAssetManager_open(assets, path, AASSET_MODE_BUFFER);
  if(!asset) return false;
  const off_t size = AAsset_getLength(asset);
  bytes.resize(static_cast<size_t>(size));
  const bool ok = AAsset_read(asset, bytes.data(), bytes.size()) == size;
  AAsset_close(asset);
  return ok;
}

bool load_lut(AAssetManager *assets, const char *path, film::Lut &lut, std::string &error)
{
  std::vector<uint8_t> bytes;
  if(!tether_read_asset(assets, path, bytes))
  {
    error = std::string("missing asset ") + path;
    return false;
  }
  return film::parse_lut(bytes.data(), bytes.size(), lut, error);
}

bool read_params(JNIEnv *env, jobjectArray names, jfloatArray values, film::FilmParams &params, film::Stages &stages)
{
  const jsize count = env->GetArrayLength(names);
  std::vector<float> v(static_cast<size_t>(count));
  env->GetFloatArrayRegion(values, 0, count, v.data());
  for(jsize i = 0; i < count; i++)
  {
    auto name = static_cast<jstring>(env->GetObjectArrayElement(names, i));
    const std::string key = str(env, name);
    env->DeleteLocalRef(name);
    if(!film::set_stage(stages, key, v[i]) && !film::set_param(params, key, v[i]))
    {
      throw_java(env, "unknown film parameter: " + key);
      return false;
    }
  }
  return true;
}

jlongArray result_info(JNIEnv *env, const film::DevelopResult &r, int orientation)
{
  const jlong out[6] = {r.width, r.height, r.passes, static_cast<jlong>(r.peak_image_bytes),
                        static_cast<jlong>(r.gpu_ms * 1000.0), orientation};
  jlongArray result = env->NewLongArray(6);
  env->SetLongArrayRegion(result, 0, 6, out);
  return result;
}

void add_note(std::string &note, const char *section, const char *key, const std::string &value)
{
  note += section;
  note += '\t';
  note += key;
  note += '\t';
  note += value;
  note += '\n';
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_org_photoall_tether_engine_TetherNative_engineCreate(JNIEnv *env, jclass,
                                                                                  jobject assets_java,
                                                                                  jboolean safe_shaders)
{
  TETHER_JNI_TRY
  AAssetManager *assets = AAssetManager_fromJava(env, assets_java);
  film::Lut filmsim, spectra;
  std::string error;
  if(!load_lut(assets, "filmsim/filmsim.lut", filmsim, error) ||
     !load_lut(assets, "filmsim/spectra-em.lut", spectra, error))
  {
    throw_java(env, error);
    return 0;
  }
  auto handle = std::make_unique<TetherEngine>();
  handle->engine = film::FilmEngine::create(filmsim, spectra, error, false, safe_shaders);
  if(!handle->engine)
  {
    throw_java(env, error);
    return 0;
  }
  return reinterpret_cast<jlong>(handle.release());
  TETHER_JNI_CATCH(env)
  return 0;
}

JNIEXPORT void JNICALL Java_org_photoall_tether_engine_TetherNative_engineDestroy(JNIEnv *env, jclass, jlong h)
{
  TETHER_JNI_TRY
  delete reinterpret_cast<TetherEngine *>(h);
  TETHER_JNI_CATCH(env)
}

JNIEXPORT jstring JNICALL Java_org_photoall_tether_engine_TetherNative_engineDevice(JNIEnv *env, jclass, jlong h)
{
  TETHER_JNI_TRY
  return env->NewStringUTF(reinterpret_cast<TetherEngine *>(h)->engine->device().name.c_str());
  TETHER_JNI_CATCH(env)
  return nullptr;
}

JNIEXPORT jobjectArray JNICALL Java_org_photoall_tether_engine_TetherNative_names(JNIEnv *env, jclass, jboolean papers)
{
  TETHER_JNI_TRY
  const char *const *names = papers ? film::kPapers : film::kFilmStocks;
  const int count = papers ? film::kPaperCount : film::kFilmCount;
  jobjectArray out = env->NewObjectArray(count, env->FindClass("java/lang/String"), nullptr);
  for(int i = 0; i < count; i++) env->SetObjectArrayElement(out, i, env->NewStringUTF(names[i]));
  return out;
  TETHER_JNI_CATCH(env)
  return nullptr;
}

JNIEXPORT jlong JNICALL Java_org_photoall_tether_engine_TetherNative_rawOpen(JNIEnv *env, jclass, jstring path,
                                                                             jint long_edge_hint)
{
  TETHER_JNI_TRY
  auto raw = std::make_unique<TetherRaw>();
  std::string error;
  camraw::DecodeOptions opts;
  opts.long_edge_hint = long_edge_hint;
  if(!camraw::decode_raw_file(str(env, path), raw->decoded, error, opts))
  {
    throw_java(env, error);
    return 0;
  }
  if(raw->decoded.bayer) camraw::estimate_noise(raw->decoded);
  return reinterpret_cast<jlong>(raw.release());
  TETHER_JNI_CATCH(env)
  return 0;
}

JNIEXPORT void JNICALL Java_org_photoall_tether_engine_TetherNative_rawRelease(JNIEnv *env, jclass, jlong h)
{
  TETHER_JNI_TRY
  delete reinterpret_cast<TetherRaw *>(h);
  TETHER_JNI_CATCH(env)
}

JNIEXPORT jstring JNICALL Java_org_photoall_tether_engine_TetherNative_rawMeta(JNIEnv *env, jclass, jlong h)
{
  TETHER_JNI_TRY
  const TetherRaw *raw = reinterpret_cast<TetherRaw *>(h);
  const camraw::RawMeta &m = raw->decoded.meta;
  const film::RawImage &r = raw->decoded.raw;
  char line[160];
  std::string out;
  auto put = [&](const char *key, const std::string &value) { out += std::string(key) + "\t" + value + "\n"; };
  put("make", m.make);
  put("model", m.model);
  put("lens", m.lens);
  put("software", m.software);
  std::snprintf(line, sizeof(line), "%.0f", m.iso);
  put("iso", line);
  std::snprintf(line, sizeof(line), "%.8g", m.shutter);
  put("shutter", line);
  std::snprintf(line, sizeof(line), "%.2g", m.aperture);
  put("aperture", line);
  std::snprintf(line, sizeof(line), "%.4g", m.focal);
  put("focal", line);
  put("time", std::to_string(m.timestamp));
  put("width", std::to_string(r.width));
  put("height", std::to_string(r.height));
  put("orientation", std::to_string(r.orientation));
  put("bits", std::to_string(m.bits));
  put("decoder", m.decoder);
  if(!raw->decoded.borrowed_matrix.empty()) put("matrix", raw->decoded.borrowed_matrix);
  put("bayer", raw->decoded.bayer ? "1" : "0");
  if(!raw->decoded.bayer) put("demosaic", raw->decoded.demosaic);
  std::snprintf(line, sizeof(line), "%.0f %.0f %.0f %.0f / %.0f", r.black[0], r.black[1], r.black[2], r.black[3], r.white);
  put("levels", line);
  const double *n = raw->decoded.as_shot_neutral;
  std::snprintf(line, sizeof(line), "%.4f %.4f %.4f", n[0], n[1], n[2]);
  put("neutral", line);
  return env->NewStringUTF(out.c_str());
  TETHER_JNI_CATCH(env)
  return nullptr;
}

JNIEXPORT jbyteArray JNICALL Java_org_photoall_tether_engine_TetherNative_embeddedPreview(JNIEnv *env, jclass,
                                                                                          jstring path)
{
  TETHER_JNI_TRY
  std::string error;
  const std::vector<uint8_t> jpeg = camraw::embedded_preview(str(env, path), error);
  if(jpeg.empty()) return nullptr;
  jbyteArray out = env->NewByteArray(static_cast<jsize>(jpeg.size()));
  env->SetByteArrayRegion(out, 0, static_cast<jsize>(jpeg.size()), reinterpret_cast<const jbyte *>(jpeg.data()));
  return out;
  TETHER_JNI_CATCH(env)
  return nullptr;
}

JNIEXPORT jlongArray JNICALL Java_org_photoall_tether_engine_TetherNative_developRaw(
    JNIEnv *env, jclass, jlong engine_h, jlong raw_h, jobjectArray names, jfloatArray values, jint max_long_edge,
    jfloat exposure_ev, jint seed, jfloat match_key, jint white, jfloat kelvin, jfloat tint, jfloat raw_denoise,
    jfloat chroma_denoise, jfloat local_tone, jboolean display_p3, jboolean output16)
{
  TETHER_JNI_TRY
  TetherEngine *engine = reinterpret_cast<TetherEngine *>(engine_h);
  TetherRaw *raw = reinterpret_cast<TetherRaw *>(raw_h);
  film::FilmParams params;
  film::DevelopOptions options;
  if(!read_params(env, names, values, params, options.stages)) return nullptr;
  options.max_long_edge = max_long_edge;
  options.exposure_ev = exposure_ev;
  options.seed = static_cast<uint32_t>(seed);
  options.match_key = match_key;
  options.raw_denoise = raw_denoise;
  options.chroma_denoise = chroma_denoise;
  options.local_tone = std::clamp(local_tone, 0.0f, 1.0f);
  options.output = display_p3 ? film::ColourSpace::DisplayP3 : film::ColourSpace::Srgb;
  // Share Photo All's 3-channel 16-bit deep develop (-25% RAM vs 4-channel rgba16)
  options.deep = output16;
  options.deep_space = display_p3 ? film::DeepSpace::DisplayP3 : film::DeepSpace::Srgb;

  std::lock_guard<std::mutex> raw_lock(raw->mutex);
  std::string error;
  const camraw::White mode = white == 1 ? camraw::White::Kelvin : camraw::White::AsShot;
  film::SourceImage source;
  std::vector<float> generic;
  float generic_key = 0.0f;
  std::string generic_meter;
  if(raw->decoded.bayer)
  {
    if(!camraw::apply_white(raw->decoded, mode, kelvin, tint, error))
    {
      throw_java(env, error);
      return nullptr;
    }
    source.raw = &raw->decoded.raw;
  }
  else
  {
    int gw = 0, gh = 0;
    if(!camraw::generic_pixels(raw->decoded, max_long_edge, mode, kelvin, tint, generic, gw, gh, error))
    {
      throw_java(env, error);
      return nullptr;
    }
    source.rgba32f = generic.data();
    source.width = gw;
    source.height = gh;
    source.space = film::ColourSpace::LinearRec2020;
    generic_key = camraw::rgba_key(generic, gw, gh);
    if(match_key > 0 && generic_key > 0) options.exposure_ev += std::log2(match_key / generic_key);
    if(match_key < 0)
    {
      const float mean = camraw::rgba_center_mean(generic, gw, gh);
      if(mean > 0)
      {
        const float metered = std::clamp(-std::log2(mean / 0.184f), -6.0f, 6.0f);
        const float ev = std::max(metered, 0.0f);
        options.exposure_ev += ev;
        char line[96];
        std::snprintf(line, sizeof(line), "测光 %.4f → %+.2f EV%s", mean, ev, ev != metered ? "（不低于拍摄曝光）" : "");
        generic_meter = line;
      }
    }
    options.match_key = 0;
    options.raw_denoise = 0;
  }
  std::lock_guard<std::mutex> lock(engine->mutex);
  // Release any lingering prior buffers before allocating for a large frame
  std::vector<uint8_t>().swap(engine->last.rgba8);
  std::vector<uint16_t>().swap(engine->last.rgb16);
  if(!engine->engine->develop(source, params, options, engine->last, error))
  {
    throw_java(env, error);
    return nullptr;
  }
  // Free generic RGBA32F staging immediately before returning
  std::vector<float>().swap(generic);

  const camraw::RawMeta &m = raw->decoded.meta;
  const film::RawImage &r = raw->decoded.raw;
  char line[160];
  add_note(engine->last.note, "RAW 数据", "相机", m.make + " " + m.model);
  add_note(engine->last.note, "RAW 数据", "解码", "LibRaw " + m.decoder);
  if(!raw->decoded.borrowed_matrix.empty())
    add_note(engine->last.note, "RAW 数据", "色彩矩阵",
             "LibRaw 未收录本机型，借用同品牌 " + raw->decoded.borrowed_matrix + " 的矩阵（颜色可能略有偏差）");
  if(raw->decoded.bayer)
  {
    std::snprintf(line, sizeof(line), "%d×%d，%d 位，黑 %.0f 白 %.0f", r.width, r.height, m.bits, r.black[0], r.white);
    add_note(engine->last.note, "RAW 数据", "传感器", line);
    std::snprintf(line, sizeof(line), "%s，增益 %.3f / %.3f / %.3f",
                  raw->decoded.engine_dng && (white != 1 || !raw->decoded.has_matrix) ? "相机记录（DNG 自带）"
                  : white == 1 ? "按色温" : "相机记录",
                  r.wb[0], r.wb[1], r.wb[2]);
    add_note(engine->last.note, "RAW 数据", "白平衡", line);
    if(match_key < 0) std::snprintf(line, sizeof(line), "%.4f（按原版测光）", film::raw_key(r));
    else std::snprintf(line, sizeof(line), "%.4f（相机 JPEG %.4f）", film::raw_key(r), match_key);
    add_note(engine->last.note, "RAW 数据", "亮度 key", line);
  }
  else
  {
    add_note(engine->last.note, "RAW 数据", "去马赛克", raw->decoded.demosaic);
    std::snprintf(line, sizeof(line), "%d×%d，%d 位", raw->decoded.rgb_width, raw->decoded.rgb_height, m.bits);
    add_note(engine->last.note, "RAW 数据", "传感器", line);
    add_note(engine->last.note, "RAW 数据", "白平衡", white == 1 ? "按色温（相机空间重新配平）" : "相机记录");
    if(match_key < 0) std::snprintf(line, sizeof(line), "%.4f（按原版测光）", generic_key);
    else std::snprintf(line, sizeof(line), "%.4f（相机 JPEG %.4f）", generic_key, match_key);
    add_note(engine->last.note, "RAW 数据", "亮度 key", line);
    if(!generic_meter.empty()) add_note(engine->last.note, "冲洗曝光", "原版曝光（中央重点）", generic_meter);
  }
  return result_info(env, engine->last, r.orientation);
  TETHER_JNI_CATCH(env)
  return nullptr;
}

JNIEXPORT jlongArray JNICALL Java_org_photoall_tether_engine_TetherNative_developBitmap(
    JNIEnv *env, jclass, jlong engine_h, jobject bitmap, jobjectArray names, jfloatArray values, jint max_long_edge,
    jfloat exposure_ev, jint seed, jfloat local_tone, jboolean display_p3, jboolean output16)
{
  TETHER_JNI_TRY
  TetherEngine *engine = reinterpret_cast<TetherEngine *>(engine_h);
  film::FilmParams params;
  film::DevelopOptions options;
  if(!read_params(env, names, values, params, options.stages)) return nullptr;
  options.max_long_edge = max_long_edge;
  options.exposure_ev = exposure_ev;
  options.seed = static_cast<uint32_t>(seed);
  options.local_tone = std::clamp(local_tone, 0.0f, 1.0f);
  options.output = display_p3 ? film::ColourSpace::DisplayP3 : film::ColourSpace::Srgb;
  options.deep = output16;
  options.deep_space = display_p3 ? film::DeepSpace::DisplayP3 : film::DeepSpace::Srgb;

  AndroidBitmapInfo info;
  void *pixels = nullptr;
  if(AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
     info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || AndroidBitmap_lockPixels(env, bitmap, &pixels) != 0)
  {
    throw_java(env, "source must be an ARGB_8888 bitmap");
    return nullptr;
  }
  std::vector<uint8_t> packed(static_cast<size_t>(info.width) * info.height * 4);
  for(uint32_t y = 0; y < info.height; y++)
    std::memcpy(&packed[static_cast<size_t>(y) * info.width * 4], static_cast<uint8_t *>(pixels) + y * info.stride,
                info.width * 4);
  AndroidBitmap_unlockPixels(env, bitmap);
  film::SourceImage source;
  source.width = static_cast<int>(info.width);
  source.height = static_cast<int>(info.height);
  source.rgba8 = packed.data();
  std::string error;
  std::lock_guard<std::mutex> lock(engine->mutex);
  std::vector<uint8_t>().swap(engine->last.rgba8);
  std::vector<uint16_t>().swap(engine->last.rgb16);
  if(!engine->engine->develop(source, params, options, engine->last, error))
  {
    throw_java(env, error);
    return nullptr;
  }
  return result_info(env, engine->last, 1);
  TETHER_JNI_CATCH(env)
  return nullptr;
}

// Copies and rotates EXIF orientation (1, 3, 6, 8) directly into the single already-oriented Java Bitmap,
// then releases native rgba8 immediately (halves peak RAM on 45-61MP vertical photos!).
JNIEXPORT void JNICALL Java_org_photoall_tether_engine_TetherNative_copyResultRotated(
    JNIEnv *env, jclass, jlong engine_h, jobject bitmap, jint orientation)
{
  TETHER_JNI_TRY
  TetherEngine *engine = reinterpret_cast<TetherEngine *>(engine_h);
  std::lock_guard<std::mutex> lock(engine->mutex);
  film::DevelopResult &last = engine->last;
  const int w = last.width, h = last.height;
  const bool turn = orientation == 6 || orientation == 8;
  const int ow = turn ? h : w, oh = turn ? w : h;

  AndroidBitmapInfo info;
  void *pixels = nullptr;
  if(AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
     info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || static_cast<int>(info.width) != ow ||
     static_cast<int>(info.height) != oh || AndroidBitmap_lockPixels(env, bitmap, &pixels) != 0)
  {
    throw_java(env, "result bitmap must be ARGB_8888 at the oriented developed size");
    return;
  }

  const uint32_t *src = reinterpret_cast<const uint32_t *>(last.rgba8.data());
  uint8_t *dst_base = static_cast<uint8_t *>(pixels);
  if(orientation == 1 || (orientation != 3 && orientation != 6 && orientation != 8))
  {
    for(int y = 0; y < oh; y++)
      std::memcpy(dst_base + static_cast<size_t>(y) * info.stride, src + static_cast<size_t>(y) * w,
                  static_cast<size_t>(ow) * 4);
  }
  else if(orientation == 6)
  {
    // 90 deg CW: dst(x, y) = src(y, h - 1 - x)
    for(int y = 0; y < oh; y++)
    {
      uint32_t *row = reinterpret_cast<uint32_t *>(dst_base + static_cast<size_t>(y) * info.stride);
      for(int x = 0; x < ow; x++) row[x] = src[static_cast<size_t>(h - 1 - x) * w + y];
    }
  }
  else if(orientation == 8)
  {
    // 270 deg CW: dst(x, y) = src(w - 1 - y, x)
    for(int y = 0; y < oh; y++)
    {
      uint32_t *row = reinterpret_cast<uint32_t *>(dst_base + static_cast<size_t>(y) * info.stride);
      const int sx = w - 1 - y;
      for(int x = 0; x < ow; x++) row[x] = src[static_cast<size_t>(x) * w + sx];
    }
  }
  else // orientation == 3 (180 deg)
  {
    for(int y = 0; y < oh; y++)
    {
      uint32_t *row = reinterpret_cast<uint32_t *>(dst_base + static_cast<size_t>(y) * info.stride);
      const uint32_t *srow = src + static_cast<size_t>(h - 1 - y) * w;
      for(int x = 0; x < ow; x++) row[x] = srow[w - 1 - x];
    }
  }
  AndroidBitmap_unlockPixels(env, bitmap);
  // Immediately release 8-bit native copy (saves 180-240 MB between high-MP shots)
  std::vector<uint8_t>().swap(last.rgba8);
  TETHER_JNI_CATCH(env)
}

JNIEXPORT void JNICALL Java_org_photoall_tether_engine_TetherNative_writeTiff(
    JNIEnv *env, jclass, jlong engine_h, jstring path, jint orientation, jboolean display_p3, jstring make,
    jstring model, jstring software, jstring description, jstring date_time)
{
  TETHER_JNI_TRY
  TetherEngine *engine = reinterpret_cast<TetherEngine *>(engine_h);
  std::lock_guard<std::mutex> lock(engine->mutex);
  film::DevelopResult &last = engine->last;
  if(last.rgb16.size() != static_cast<size_t>(last.width) * last.height * 3)
  {
    throw_java(env, "没有 16 位冲洗结果");
    return;
  }
  tiff16::Meta meta{str(env, make), str(env, model), str(env, software), str(env, description), str(env, date_time)};
  std::string error;
  const bool ok =
      tiff16::write(str(env, path), last.rgb16.data(), last.width, last.height, orientation, display_p3, meta, error);
  std::vector<uint16_t>().swap(last.rgb16); // hundreds of MB: released immediately
  if(!ok) throw_java(env, error);
  TETHER_JNI_CATCH(env)
}

JNIEXPORT jstring JNICALL Java_org_photoall_tether_engine_TetherNative_lastNote(JNIEnv *env, jclass, jlong engine_h)
{
  TETHER_JNI_TRY
  TetherEngine *engine = reinterpret_cast<TetherEngine *>(engine_h);
  std::lock_guard<std::mutex> lock(engine->mutex);
  return env->NewStringUTF(engine->last.note.c_str());
  TETHER_JNI_CATCH(env)
  return nullptr;
}

JNIEXPORT void JNICALL Java_org_photoall_tether_engine_TetherNative_setCreativeLut(JNIEnv *env, jclass, jlong engine_h,
                                                                                   jbyteArray rgb, jint size,
                                                                                   jfloat strength)
{
  TETHER_JNI_TRY
  TetherEngine *engine = reinterpret_cast<TetherEngine *>(engine_h);
  std::vector<uint8_t> table;
  if(rgb)
  {
    table.resize(static_cast<size_t>(env->GetArrayLength(rgb)));
    env->GetByteArrayRegion(rgb, 0, static_cast<jsize>(table.size()), reinterpret_cast<jbyte *>(table.data()));
    if(table.size() != static_cast<size_t>(size) * size * size * 3)
    {
      throw_java(env, "creative LUT size mismatch");
      return;
    }
  }
  std::string error;
  std::lock_guard<std::mutex> lock(engine->mutex);
  if(!engine->engine->set_creative_lut(rgb ? table.data() : nullptr, size, strength, error)) throw_java(env, error);
  TETHER_JNI_CATCH(env)
}

} // extern "C"
