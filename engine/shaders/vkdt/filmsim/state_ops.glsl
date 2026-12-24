// state_ops.glsl: operations over the explicitly declared filmsim state SSBO.

vec3 eval_density(vec3 y, vec3 scale[3], vec3 bias[3], vec3 amps[3], float mix_ex)
{
  mix_ex = clamp(mix_ex, 0.0, 1.0);
  vec3 density_cmy = vec3(0.0);
  [[unroll]] for(int l = 0; l < 3; l++)
  {
    vec3 z = clamp(y * scale[l] + bias[l], vec3(-10.0), vec3(10.0));
    density_cmy += amps[l] * density_cdf(z, mix_ex);
  }
  return density_cmy;
}

vec3 eval_film_density(vec3 y)
{
  return eval_density(y, prep.film.model_scale_film, prep.film.model_bias_film, prep.film.model_amps_film, params.exhaust);
}

vec3 eval_paper_density(vec3 y)
{
  return eval_density(y, prep.paper.model_scale, prep.paper.model_bias, prep.paper.model_amps, params.p_exh);
}

vec3 coupler_inhibit_pre_blur(vec3 d)
{
  if(prep.film.model_positive_film != 0) return prep.film.M * max(prep.film.model_dmax - d, vec3(0.0));
  // Reference spektrafilm applies linear DIR coupler inhibition M * d.
  // Default langmuir = 1.5 maps cleanly to linear d; values < 1.5 engage smooth Langmuir
  // highlight saturation (limiting inhibition at high density), values > 1.5 gently boost it.
  vec3 lk = max(vec3(params.langmuir_r, params.langmuir_g, params.langmuir_b), vec3(1e-3));
  vec3 dmax = max(prep.film.model_dmax, vec3(1e-4));
  vec3 eff = d;
  [[unroll]] for(int ch = 0; ch < 3; ch++)
  {
    if(lk[ch] < 1.499)
    {
      float ke = lk[ch] / max(1.5 - lk[ch], 1e-4);
      eff[ch] = d[ch] * (ke + 0.5) * dmax[ch] / max(ke * dmax[ch] + d[ch], 1e-6);
    }
    else if(lk[ch] > 1.501)
    {
      eff[ch] = d[ch] * max(0.0, 1.0 + 0.25 * log2(lk[ch] / 1.5) * (d[ch] / dmax[ch] - 0.5));
    }
  }
  return prep.film.M * eff;
}

vec3 coupler_saturate_post_blur(vec3 c)
{
  // the reference spektrafilm's reversal inhibitors act linearly, as the negatives' do;
  // filmsim's saturation of them held the slides' interimage colour back (chart dE 3.1 -> 1.75)
  return c;
}
