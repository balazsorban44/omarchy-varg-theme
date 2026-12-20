// The fire of the desktop's rune cursor, ported from
// plugins/balazsorban44.rune-cursor/ui/fire.frag (the comments there explain it).
// Different here: the bed follows the finger and the flames trail along its path, it
// burns downwards as well, the two sides differ, the core is broken up instead of solid,
// and the flames let go of the bed raggedly.
precision highp float;
varying vec2 vUv;
uniform vec2 fireSize;   // window size in pixels
uniform vec2 corner;     // the window's top left on the screen, in pixels
uniform vec2 finger;     // the bed on the screen, in pixels
uniform float unit;      // pixels in a design pixel
// Where the finger was STEP seconds apart going back, from where it is now, in design
// pixels, right and up.
const int POINTS = 24;
const float STEP = 0.05;
uniform vec2 trail[POINTS];
uniform float held;      // seconds since the fire was lit
uniform float released;  // seconds since feeding stopped, -1 while it is fed
uniform float cell;      // the size of a dither cell, in pixels
uniform float seed;      // differs from fire to fire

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
  float fed = mix(0.2, 1.0, smoothstep(0.0, 1.5, tau));
  if (released >= 0.0) fed *= 1.0 - smoothstep(-0.12, 0.2, tau - (held - released + gateJitter));
  return fed;
}

// Air rises faster the hotter and higher it is: y = B t + A t^2 / 2.
const float B = 60.0;
const float A = 180.0;
// Below the bed it drips, slower.
const float FALL = 55.0;

float rise(float age) {
  return B * age + A * age * age / 2.0;
}

// One value left of the middle and another right of it, so the sides never match.
float uneven(float x, float t, float at) {
  return mix(noise(vec2(t, at)), noise(vec2(t * 1.3 + 40.0, at + 9.0)), smoothstep(-7.0, 7.0, x));
}

void main() {
  vec2 ci = floor((vUv * fireSize + corner) / cell);
  vec2 cp = (ci + 0.5) * cell;
  // Design pixels from the bed, right and up.
  vec2 q = vec2(cp.x - finger.x, finger.y - cp.y) / unit;
  float cu = cell / unit;
  float s = seed * 17.0;

  // Nothing at the edges of the window.
  vec2 local = cp - corner;
  vec2 edge = min(local, fireSize - local) / unit;
  float mask = smoothstep(4.0, 26.0, edge.x) * smoothstep(3.0, 20.0, edge.y);

  // The air that left the bed `age` ago rose from where the finger was then. Find the
  // nearest of it: its age, and how far to the side of its path this pixel is.
  float best = 1e9, age = 0.0, side = 0.0, ahead = 0.0, stretch = 1.0;
  vec2 from = trail[0];
  for (int i = 1; i < POINTS; i++) {
    float a = float(i) * STEP;
    vec2 to = trail[i] + vec2(0.0, rise(a));
    vec2 path = to - from;
    float len = max(length(path), 0.001);
    vec2 along = path / len;
    vec2 d = q - from;
    float t = dot(d, along);
    float over = t - clamp(t, 0.0, len);
    float across = d.x * along.y - d.y * along.x;
    float far = across * across + over * over;
    if (far < best) {
      best = far;
      age = a - STEP + STEP * clamp(t / len, 0.0, 1.0);
      side = across;
      ahead = over;
      stretch = len / (rise(a) - rise(a - STEP));
    }
    from = to;
  }
  float born = held - age;

  // The air swerves as it climbs, leans, and is torn sideways at every height.
  float sway = (noise(vec2(born * 2.0 + s, 3.7)) - 0.5) * 26.0 * smoothstep(0.0, 0.9, age)
    + (noise(vec2(born * 7.0 + s, 8.1)) - 0.5) * 9.0 * smoothstep(0.0, 0.5, age)
    + (fract(seed * 7.3) - 0.5) * 22.0 * age;
  float x = side - sway;
  x += (noise(vec2(side * 0.06 + s, born * 3.4)) - 0.5) * 20.0 * smoothstep(0.0, 0.25, age);
  float gate = (noise(vec2(x * 0.13 + s, 1.3)) - 0.5) * 0.3;
  float e = feed(born, gate);

  float tongue = noise(vec2(x * 0.10 + s * 0.37, born * 2.8));
  float breakup = mix(1.0, smoothstep(0.32, 0.68, tongue), smoothstep(0.04, 0.4, age));
  float width = mix(25.0, 13.0, smoothstep(0.0, 1.0, age)) * mix(0.55, 1.0, e);
  width *= 0.5 + 1.0 * uneven(x, born * 3.1 + s, 5.2);
  float body = exp(-x * x / (width * width) - ahead * ahead / 64.0);
  // Some tongues reach higher than others; a young fire reaches the least.
  float reach = (0.75 + 0.37 * noise(vec2(x * 0.07 + s * 0.11, born * 1.6))) * mix(0.5, 1.0, e);
  float life = 1.0 - pow(clamp(age / reach, 0.0, 1.0), 1.5);
  // A quick finger spreads it thinner.
  float flame = e * body * breakup * life * 1.05 * mix(1.0, 0.6, smoothstep(1.5, 8.0, stretch));

  // Below the bed it drips, at its own length in every column.
  float depth = max(-q.y, 0.0);
  float drip = depth / FALL;
  float dx = q.x + (noise(vec2(drip * 3.0 - held * 2.0 + s, 6.6)) - 0.5) * 16.0;
  float de = feed(held - drip, gate);
  if (depth > 0.0) {
    float down = mix(0.1, 0.85, noise(vec2(dx * 0.16 + s * 0.23, held * 2.5)));
    float dw = 22.0 * (0.45 + 1.1 * uneven(dx, held * 2.3 + s, 2.4)) * mix(1.0, 0.6, drip);
    flame = max(flame, de * exp(-dx * dx / (dw * dw)) * (1.0 - pow(clamp(drip / down, 0.0, 1.0), 1.5)));
  }

  // The bed: wider than tall, licking, longer now on one side and now on the other.
  float bx = q.x + (noise(vec2(held * 1.9 + s, 4.4)) - 0.5) * 14.0;
  float by = q.y + (noise(vec2(q.x * 0.055 + s, held * 2.2)) - 0.5) * (10.0 + 0.9 * abs(q.x));
  float bw = 27.0 * (0.4 + 1.0 * uneven(bx, held * 2.7 + s, 7.7));
  float lick = noise(vec2(q.x * 0.11 + s, held * 7.0));
  float bed = exp(-bx * bx / (bw * bw) - by * by / 80.0);
  bed *= feed(held, gate) * (0.3 + 0.7 * lick);

  float heat = max(flame, bed);
  // Embers break into flecks as they climb, the hot core less so.
  float fleck = noise(ci / 3.0 + vec2(s, -held * 2.2));
  heat *= mix(0.5 + 0.6 * smoothstep(0.3, 0.7, fleck), 0.25 + 1.5 * smoothstep(0.42, 0.78, fleck), smoothstep(0.12, 0.6, age));
  heat *= mask;

  float threshold = bayer(ci);
  float shade = 0.0;
  vec3 color = EMBER;
  if (heat * 1.5 > threshold) { shade = 1.0; color = DEEP_EMBER; }
  if (heat > threshold) { color = EMBER; }
  if (heat - 0.9 > threshold) { color = DEEP_EMBER; }

  // Loose flecks: single cells that leave the flame and climb on their own,
  // stepping up a cell at a time. Each takes its birth from the bed's feed.
  float high = rise(age);
  for (int layer = 0; layer < 2; layer++) {
    float fl = float(layer);
    float speed = mix(75.0, 125.0, fl);
    vec2 cellUp = vec2(ci.x, -ci.y - floor(held * speed / cu));
    float fe = feed(held - high / speed, gate);
    float column = exp(-(x * x + ahead * ahead) / (34.0 * 34.0));
    float zone = smoothstep(14.0, 55.0, high) * (1.0 - smoothstep(95.0, 160.0, high));
    // They cool as they climb, so none outlives the second after release.
    float chance = 0.05 * fe * column * zone * (1.0 - smoothstep(0.65, 1.0, high / speed));
    if (hash(cellUp + vec2(s, fl * 71.0)) < chance && mask > 0.6) {
      shade = 1.0;
      color = EMBER;
    }
  }

  // A few drip off the underside.
  vec2 cellDown = vec2(ci.x, ci.y - floor(held * FALL / cu));
  float under = exp(-dx * dx / (22.0 * 22.0)) * smoothstep(6.0, 16.0, depth) * (1.0 - smoothstep(0.5, 0.95, drip));
  if (hash(cellDown + vec2(s, 33.0)) < 0.07 * de * under && mask > 0.6) {
    shade = 1.0;
    color = EMBER;
  }

  if (shade < 0.5) discard;
  gl_FragColor = vec4(color, 1.0);
}
