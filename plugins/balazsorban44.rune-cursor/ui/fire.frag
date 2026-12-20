#version 440
// The hold-to-burn fire of balazsorban.com's forest (HEAT and FOREST in
// components/varg/forest-webgl.ts), worked out in one pass with no state: the
// heat at a pixel is read off the moment its air left the bed, which follows
// from how high up it is. Cells of `cell` pixels are either EMBER, DEEP_EMBER
// or nothing, chosen by the same 8x8 Bayer threshold.
//
// Lengths below are "design pixels", those of a rune scale of 0.75; the window
// is 140 x 230 of them and the bed sits 30 up from its bottom edge.

layout(location = 0) in vec2 qt_TexCoord0;
layout(location = 0) out vec4 fragColor;

layout(std140, binding = 0) uniform buf {
  mat4 qt_Matrix;
  float qt_Opacity;
  vec2 fireSize;   // window size in pixels
  float held;      // seconds since the fire was lit
  float released;  // seconds since feeding stopped, -1 while it is fed
  float cell;      // the size of a dither cell, in pixels
  float seed;      // differs from fire to fire
};

const vec3 DEEP_EMBER = vec3(220.0, 69.0, 6.0) / 255.0;
const vec3 EMBER = vec3(255.0, 90.0, 54.0) / 255.0;

// The site's value noise.
float hash(vec2 p) {
  vec2 q = fract(p * vec2(123.34, 456.21));
  q += dot(q, q + 45.32);
  return fract(q.x * q.y);
}

float noise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  vec2 u = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), u.x),
             mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), u.x), u.y);
}

float bit(float n, float i) {
  return mod(floor(n / exp2(i)), 2.0);
}

// The site's 8x8 Bayer matrix, from its bits: x0^y0, y0, x1^y1, y1, x2^y2, y2
// (most significant first).
float bayer(vec2 cell) {
  vec2 c = mod(cell, 8.0);
  float v = 0.0;
  for (int i = 0; i < 3; i++) {
    float fi = float(i);
    float x = bit(c.x, fi);
    float y = bit(c.y, fi);
    v += abs(x - y) * exp2(5.0 - 2.0 * fi) + y * exp2(4.0 - 2.0 * fi);
  }
  return (v + 0.5) / 64.0;
}

// How hard the bed fed the air that left it `tau` seconds after the fire was lit.
float feed(float tau, float gateJitter) {
  if (tau < 0.0) return 0.0;
  if (released >= 0.0 && tau > held - released + gateJitter) return 0.0;
  return mix(0.2, 1.0, smoothstep(0.0, 1.5, tau));
}

// Air rises faster the hotter and higher it is: y = B t + A t^2 / 2.
const float B = 60.0;
const float A = 180.0;

void main() {
  float k = fireSize.x / 140.0;
  vec2 pixel = qt_TexCoord0 * fireSize;
  vec2 ci = floor(pixel / cell);
  vec2 cp = (ci + 0.5) * cell;
  vec2 origin = vec2(fireSize.x * 0.5, fireSize.y - 30.0 * k);
  // Design pixels from the bed, up and right.
  vec2 q = vec2(cp.x - origin.x, origin.y - cp.y) / k;
  float cu = cell / k;
  float s = seed * 17.0;

  // Nothing at the edges of the window.
  vec2 edge = vec2(min(cp.x, fireSize.x - cp.x), min(cp.y, fireSize.y - cp.y)) / k;
  float mask = smoothstep(4.0, 26.0, edge.x) * smoothstep(3.0, 20.0, edge.y);

  float y = max(q.y, 0.0);
  float age = (-B + sqrt(B * B + 2.0 * A * y)) / A;
  float born = held - age;

  // The air swerves as it climbs, and a column of it is a tongue or a gap.
  float sway = (noise(vec2(born * 2.0 + s, 3.7)) - 0.5) * 2.0 * 10.0 * smoothstep(0.0, 0.9, age)
    + (noise(vec2(born * 7.0 + s, 8.1)) - 0.5) * 5.0 * smoothstep(0.0, 0.5, age);
  float x = q.x - sway;
  float gate = (noise(vec2(x * 0.13 + s, 1.3)) - 0.5) * 0.3;
  float e = feed(born, gate);

  float tongue = noise(vec2(x * 0.10 + s * 0.37, born * 2.8));
  float breakup = mix(1.0, smoothstep(0.32, 0.68, tongue), smoothstep(0.04, 0.4, age));
  float width = mix(25.0, 13.0, smoothstep(0.0, 1.0, age)) * mix(0.55, 1.0, e);
  float body = exp(-x * x / (width * width));
  // Some tongues reach higher than others; a young fire reaches the least.
  float reach = (0.85 + 0.27 * noise(vec2(x * 0.07 + s * 0.11, born * 1.6))) * mix(0.5, 1.0, e);
  float life = 1.0 - pow(clamp(age / reach, 0.0, 1.0), 1.5);
  float flame = e * body * breakup * life * 1.6;

  // The bed: wider than tall, licking.
  float lick = noise(vec2(q.x * 0.11 + s, held * 7.0));
  float bed = exp(-q.x * q.x / (38.0 * 38.0) - q.y * q.y / (7.0 * 7.0));
  bed *= feed(held, 0.0) * (0.45 + 1.1 * lick);

  float heat = max(flame, bed);
  // Embers break into flecks as they climb; only the hot core stays whole.
  float fleck = noise(ci / 3.0 + vec2(s, -held * 2.2));
  heat *= mix(1.0, 0.25 + 1.5 * smoothstep(0.42, 0.78, fleck), smoothstep(0.12, 0.6, age));
  heat *= mask;

  float threshold = bayer(ci);
  float shade = 0.0;
  vec3 color = EMBER;
  if (heat * 1.5 > threshold) { shade = 1.0; color = DEEP_EMBER; }
  if (heat > threshold) { color = EMBER; }
  if (heat - 0.9 > threshold) { color = DEEP_EMBER; }

  // Loose flecks: single cells that leave the flame and climb on their own,
  // stepping up a cell at a time. Each takes its birth from the bed's feed.
  for (int layer = 0; layer < 2; layer++) {
    float fl = float(layer);
    float rise = mix(75.0, 125.0, fl);
    float steps = floor(held * rise / cu);
    vec2 cellUp = vec2(ci.x, -ci.y - steps);
    float fborn = held - max(q.y, 0.0) / rise;
    float fe = feed(fborn, gate);
    float column = exp(-q.x * q.x / (34.0 * 34.0));
    float zone = smoothstep(14.0, 55.0, q.y) * (1.0 - smoothstep(95.0, 160.0, q.y));
    // They cool as they climb, so none outlives the second after release.
    float chance = 0.05 * fe * column * zone * (1.0 - smoothstep(0.65, 1.0, max(q.y, 0.0) / rise));
    if (hash(cellUp + vec2(s, fl * 71.0)) < chance && mask > 0.6) {
      shade = 1.0;
      color = EMBER;
    }
  }

  if (shade < 0.5) discard;
  fragColor = vec4(color * shade, shade) * qt_Opacity;
}
