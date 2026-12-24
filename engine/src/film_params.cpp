#include "film_params.h"

#include <algorithm>

#include "vkdt/pos_wb.h"
#include "vkdt/wb.h"

namespace film {

static_assert(sizeof(wb) / sizeof(wb[0]) == kFilmCount, "wb.h out of sync with kFilmStocks");
static_assert(sizeof(wb[0]) / sizeof(wb[0][0]) == kPaperCount, "wb.h out of sync with kPapers");
static_assert(sizeof(pos_wb) / sizeof(pos_wb[0]) == kFilmCount, "pos_wb.h out of sync with kFilmStocks");

namespace {

struct Field
{
  std::string_view name;
  size_t offset;
  bool integer;
};

#define FLOAT(n, m) Field{n, offsetof(FilmParams, m), false}
#define INT(n, m) Field{n, offsetof(FilmParams, m), true}
constexpr Field kFields[] = {
    INT("process", process),       INT("film", film),
    FLOAT("ev film", ev_film),     FLOAT("f base", f_base),
    FLOAT("g film", gamma_film),   FLOAT("g fast", g_fast),
    FLOAT("g slow", g_slow),       FLOAT("exhaust", exhaust),
    FLOAT("hl boost", hl_boost_ev), INT("paper", paper),
    FLOAT("ev paper", ev_paper),   FLOAT("p base", p_base),
    FLOAT("g paper", gamma_paper), FLOAT("g fast p", g_fast_p),
    FLOAT("g slow p", g_slow_p),   FLOAT("p exh", p_exh),
    FLOAT("glare", glare),         FLOAT("filter c", filter_c),
    FLOAT("filter m", filter_m),   FLOAT("filter y", filter_y),
    FLOAT("tune m", tune_m),       FLOAT("tune y", tune_y),
    INT("preflash", preflash),     FLOAT("pf ev", pf_ev),
    FLOAT("pf m", pf_m),           FLOAT("pf y", pf_y),
    INT("couplers", couplers),     FLOAT("cp amt", cp_amt),
    FLOAT("lang r", langmuir_r),   FLOAT("lang g", langmuir_g),
    FLOAT("lang b", langmuir_b),   FLOAT("cp rad", couplers_radius),
    INT("halation", halation),     FLOAT("radius", halation_radius),
    FLOAT("hal amt", halation_amount), FLOAT("hal mids", halation_midtones),
    INT("hal bnc", hal_bnc),       FLOAT("hal dec", hal_dec),
    FLOAT("scat amt", scat_amt),   INT("grain", grain),
    FLOAT("size", grain_size),     FLOAT("uniform", grain_uniformity),
    FLOAT("scan ill", scan_ill),   FLOAT("scne ill", scene_ill),
    FLOAT("tint", scene_tint),     FLOAT("film ill", film_ill),
    FLOAT("grain amt", grain_amount),
    FLOAT("p gamma r", gamma_p_r), FLOAT("p gamma g", gamma_p_g), FLOAT("p gamma b", gamma_p_b),
    FLOAT("uv cut", uv_cut),       FLOAT("ir cut", ir_cut),
};
#undef FLOAT
#undef INT

} // namespace

bool set_param(FilmParams &params, std::string_view name, float value)
{
  // the frame's long edge in millimetres (the block keeps micrometres; 0 = filmsim's own)
  if(name == "frame mm") { params.frame_um = value > 0.0f ? std::clamp(value, 10.0f, 250.0f) * 1000.0f : 0.0f; return true; }
  constexpr std::string_view strength = "strength ";
  if(name.substr(0, strength.size()) == strength && name.size() == strength.size() + 1)
  {
    const size_t channel = std::string_view("rgb").find(name.back());
    if(channel == std::string_view::npos) return false;
    params.halation_strength[channel] = value;
    return true;
  }
  for(const Field &field : kFields)
  {
    if(field.name != name) continue;
    char *base = reinterpret_cast<char *>(&params) + field.offset;
    if(field.integer) *reinterpret_cast<int32_t *>(base) = static_cast<int32_t>(value);
    else *reinterpret_cast<float *>(base) = value;
    return true;
  }
  return false;
}

static bool lab_root(CustomStock &c, std::string_view name, float value)
{
  struct Three
  {
    const char *key;
    float *at;
    float lo, hi;
  };
  const Three three[] = {
      {"lab width ", c.width, 0.5f, 2.0f},       {"lab dye shift ", c.dye_shift, -40.0f, 40.0f},
      {"lab dye width ", c.dye_width, 0.5f, 2.0f}, {"lab contrast ", c.contrast, 0.4f, 2.5f},
      {"lab speed ", c.speed, -1.0f, 1.0f},       {"lab coupler ", c.coupler, 0.0f, 3.0f},
  };
  for(const Three &t : three)
  {
    const std::string_view key(t.key);
    if(name.size() != key.size() + 1 || name.substr(0, key.size()) != key) continue;
    const char ch = name.back();
    const int k = ch == 'r' || ch == 'c' ? 0 : ch == 'g' || ch == 'm' ? 1 : ch == 'b' || ch == 'y' ? 2 : -1;
    if(k < 0) return false;
    t.at[k] = std::clamp(value, t.lo, t.hi);
    return true;
  }
  if(name == "lab mask") c.mask = std::clamp(value, 0.0f, 2.0f);
  else if(name == "lab latitude") c.latitude = std::clamp(value, 0.5f, 2.0f);
  else if(name == "lab toe") c.toe = std::clamp(value, 0.4f, 3.0f);
  else if(name == "lab shoulder") c.shoulder = std::clamp(value, 0.4f, 3.0f);
  else if(name == "lab dmax") c.dmax = std::clamp(value, 0.5f, 1.5f);
  else if(name == "lab grain") c.grain = std::clamp(value, 0.25f, 4.0f);
  else if(name == "lab halation") c.halation = std::clamp(value, 0.0f, 4.0f);
  else return false;
  return true;
}

bool set_stage(Stages &stages, std::string_view name, float value)
{
  if(name == "stage film") stages.film = value != 0.0f;
  else if(name == "stage print") stages.print = value != 0.0f;
  else if(name == "stage restore") stages.restore = std::clamp(value, 0.0f, 1.0f);
  else if(name == "stage baseline") stages.baseline = value != 0.0f;
  else if(name == "stage temp") stages.temp = std::clamp(value, -1.0f, 1.0f);
  else if(name == "stage tint") stages.tint = std::clamp(value, -1.0f, 1.0f);
  else if(name == "stage match lift") stages.match_lift = value != 0.0f;
  else if(name == "stage display") stages.display = value != 0.0f;
  else if(name == "stage meter") stages.meter = value != 0.0f;
  else if(name == "stage diffusion") stages.diffusion = std::clamp(static_cast<int>(value + 0.5f), 0, 4);
  else if(name == "stage diff amt") stages.diff_amount = std::clamp(value, 0.0f, 1.0f);
  else if(name == "stage diff size") stages.diff_size = std::clamp(value, 0.1f, 5.0f);
  else if(name == "stage diff warm") stages.diff_warm = std::clamp(value, -1.0f, 1.0f);
  else if(name == "stage gamut") stages.gamut = value != 0.0f;
  else if(name == "stage negative") stages.negative = value != 0.0f;
  else if(name == "stage grain blur") stages.grain_blur = std::clamp(value, 0.0f, 3.0f);
  else if(name == "stage scan blur") stages.scan_blur = std::clamp(value, 0.0f, 10.0f);
  else if(name == "stage scan sharp") stages.scan_sharp = std::clamp(value, 0.0f, 4.0f);
  else if(name == "stage scan radius") stages.scan_radius = std::clamp(value, 0.3f, 10.0f);
  else if(name == "stage black") stages.black = std::clamp(value, 0.0f, 0.3f);
  else if(name == "stage white") stages.white = std::clamp(value, 0.5f, 2.0f);
  else if(name == "stage white mode") stages.white_expand = value >= 0.5f;
  else if(name == "stage clip ev") stages.clip_ev = std::clamp(value, 0.0f, 4.0f);
  else if(name == "lab base") stages.custom.base = value < 0.0f ? -1 : std::min(static_cast<int>(value + 0.5f), kFilmCount - 1);
  else if(name == "lab mix") stages.custom.mix = value < 0.0f ? -1 : std::min(static_cast<int>(value + 0.5f), kFilmCount - 1);
  else if(name == "lab amount") stages.custom.amount = std::clamp(value, 0.0f, 1.0f);
  else if(name == "lab shift r") stages.custom.shift[0] = std::clamp(value, -40.0f, 40.0f);
  else if(name == "lab shift g") stages.custom.shift[1] = std::clamp(value, -40.0f, 40.0f);
  else if(name == "lab shift b") stages.custom.shift[2] = std::clamp(value, -40.0f, 40.0f);
  else if(lab_root(stages.custom, name, value)) {}
  else return false;
  return true;
}

bool CustomStock::roots() const
{
  const CustomStock n;
  for(int k = 0; k < 3; k++)
    if(dye_shift[k] != n.dye_shift[k] || dye_width[k] != n.dye_width[k] || contrast[k] != n.contrast[k] ||
       speed[k] != n.speed[k] || coupler[k] != n.coupler[k])
      return true;
  return mask != n.mask || latitude != n.latitude || toe != n.toe || shoulder != n.shoulder || dmax != n.dmax ||
         grain != n.grain || halation != n.halation;
}

bool CustomStock::operator==(const CustomStock &o) const
{
  for(int k = 0; k < 3; k++)
    if(shift[k] != o.shift[k] || width[k] != o.width[k] || dye_shift[k] != o.dye_shift[k] ||
       dye_width[k] != o.dye_width[k] || contrast[k] != o.contrast[k] || speed[k] != o.speed[k] ||
       coupler[k] != o.coupler[k])
      return false;
  return base == o.base && mix == o.mix && amount == o.amount && mask == o.mask && latitude == o.latitude &&
         toe == o.toe && shoulder == o.shoulder && dmax == o.dmax && grain == o.grain && halation == o.halation;
}

FilmParams resolve_auto_balance(const FilmParams &params, const CustomStock *custom)
{
  FilmParams out = params;
  out.film = std::clamp(out.film, 0, kFilmCount - 1);
  out.paper = std::clamp(out.paper, 0, kPaperCount - 1);
  if(out.filter_c != kBalanceAuto && out.filter_c != kBalanceReference) return out;
  // Same rule as filmsim_apply_wb_auto: scanned positives balance at the scan,
  // everything else under the enlarger. The reference mode prints every stock
  // with the reference film's neutral filter pack, so each keeps its own colour.
  const int film = out.filter_c == kBalanceReference ? kReferenceFilm : out.film;
  const bool positive = out.process == kProcessScanNegative;
  if(positive)
  { // a slide is scanned as it is, under the viewing lamp with no filter pack (as the
    // reference spektrafilm does; filmsim's fitted pos_wb pack turned cyans blue)
    out.filter_c = out.filter_m = out.filter_y = 0.0f;
    return out;
  }
  float v[4];
  for(int i = 0; i < 4; i++) v[i] = wb[film][out.paper][i];
  // a blended film of the user's own: the two films' fitted packs blended alike
  if(custom && out.filter_c == kBalanceAuto && custom->base == film && custom->mix >= 0 && custom->amount > 0.0f)
    for(int i = 0; i < 4; i++) v[i] += (wb[custom->mix][out.paper][i] - v[i]) * custom->amount;
  out.ev_paper += v[0];
  out.filter_c = v[1];
  out.filter_m = v[2];
  out.filter_y = v[3];
  return out;
}

} // namespace film
