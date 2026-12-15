// Procedural shelf textures. Run render-sky.sh to rebuild the WebP files.
// Rendering takes no inputs. The PRNG stream is shared by both plates.

#include <vector>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <random>

using namespace std;

double clamp(double a) { return min(1., max(0., a)); }

double ease(double x) { return x*x*(3.-2.*x); }

double hashNoise(int x, int y, int s = 99) {
  uint32_t a = x*0xade2c17du ^ y*0xca4c3e77u ^ s*0x7441997fu;
  a ^= a >> 16;
  a *= 0x7feb352d;
  a ^= a >> 15;
  a *= 0x846ca68b;
  a ^= a >> 16;
  return a/4294967295.;
}

double mix(double a, double b, double t) { return a*(1.-t)+b*t; }

double noise(double x, double y, int s = 13) {
  int a = floor(x), b = floor(y);
  double u = ease(x-a), v = ease(y-b);
  return mix(mix(hashNoise(a, b, s), hashNoise(a+1, b, s), u), mix(hashNoise(a, b+1, s), hashNoise(a+1, b+1, s), u), v);
}

// Rotating between octaves avoids axis-aligned artifacts from the value-noise lattice.
double fbm(double x, double y, int seed = 6, int lim = 9, double rough = .57) {
  double f = 0, weight = 1, amp = 0;
  for (int j = 0; j<lim; j++) {
    f += (noise(x, y, seed+j)*2-1)*weight;
    amp += weight;
    weight *= rough;
    double xx = x*1.826+y*.884;
    y = y*1.826-x*.884;
    x = xx;
  }
  return f/amp;
}

double sq(double x) { return x*x; }

struct V {
  double x, y, z;
  V operator+(V b) const { return {x+b.x, y+b.y, z+b.z}; }
  V operator*(double f) const { return {x*f, y*f, z*f}; }
  double dot(V b) const { return x*b.x+y*b.y+z*b.z; }
  V unit() const { return (*this)*(1./sqrt(dot(*this))); }
};

bool finish(FILE *fd) {
  bool success = !ferror(fd);
  return fclose(fd) == 0 && success;
}

int main() {
  // Domain-warped nebula with cool reflective dust and warm backlighting.
  int w = 864, h = 1472;
  vector<V> sky(w*h);
  for (int j = 0; j<h; j++) for (int i = 0; i<w; i++) {
    double x = (i-w*.5)/w, y = (j-h*.5)/w;
    double a = fbm(x*3, y*3, 67), b = fbm(x*4, y*4, 3);
    double c = fbm(x*8 + a*3, y*8+b*3, 5, 8, .64);
    double d = fbm(x*13 + c*2 + b*2, y*13 + a*4 - b, 8, 7, .57);
    double e = fbm(x*28+d*1.1, y*28-c*2.8, 7, 5);
    double v = (y+.41*x-.18*sin(5*x+2)+a*.45+c*.33);
    double dust = exp(-sq(v*2.67));
    double column = exp(-sq((x+.23*y + b*.38-d*.09)*3.5));
    double core = exp(-sq((v+.09*c)*11));
    double veil = (.86*column+.57*dust)/(1.94 + 1.46*abs(v));
    double m = clamp(.54+a*.4+c*.8+d*.34+e*.2);
    double f = pow(m, 1.9)*veil+core*.62*m;
    double filament = .29*exp(-sq((b-.13+a*.27+d*.12+c*.2)*30))*m;
    double rim = clamp(.25+fbm(x*4, y*4, 21)*1.8);
    double occlusion = clamp(.56-c+.67*d+e*.35);
    V col = V{.022, .058, .146}+V{.032, .12, .32}*(.34+.66*veil) + V{.41, .73, 1.2}*(f+filament)
      + V{.22, .072, .36}*(rim*(veil*.72+.34*core))+V{.39, .20, .115}*(pow(dust, 1.77)*occlusion*m);
    col = col*(.43+.67*occlusion) + V{.27, .42, .75}*max(0., (.22+d+e)*veil*.48);
    double grain = (hashNoise(i, j)-.5)*(.018+.085*f);
    sky[j*w+i] = col+V{1, 1, 1}*grain;
  }

  // Star cores and the broader soft glow of their point spread.
  mt19937 rnd(123);
  auto sample = [&] { return rnd()/double(rnd.max()); };
  for (int j = 0; j<26000; j++) {
    double x = sample()*w, y = sample()*h;
    double br = pow(sample(), 9)*.71+.07, size = .24+.71*pow(sample(), 9);
    if (j%1283 == 0) {br = 1.11; size = 2.61; }
    int limit = br>.8?25:3;
    V col = (j%5 == 0?V{1, .84, .64}:V{.76, .89, 1})*br;
    for (int b = -limit; b <= limit; b++) for (int a = -limit; a <= limit; a++) {
      int u = int(x)+a, v = int(y)+b;
      if (u<0 || v<0 || u >= w || v >= h) continue;
      double l = sq(u-x)+sq(v-y);
      double f = exp(-l/sq(size))+.21*exp(-l/sq(size*4.8));
      sky[v*w+u] = sky[v*w+u]+col*f;
    }
  }
  auto pixel = [](FILE* fd, V p, double alpha) {
    for (auto c:{p.x, p.y, p.z, alpha}) fputc(int(clamp(c)*255+.5), fd);
  };
  FILE *fd = fopen("sky.raw", "wb");
  if (!fd) return 1;
  for (V p : sky) pixel(fd, p, 1);
  if (!finish(fd)) return 1;

  // Build height and albedo before lighting to let overlapping impact basins intersect.
  const int M = 624;
  vector<double> alt(M*M), albedo(M*M);
  for (int j = 0; j<M; j++) for (int i = 0; i<M; i++) {
    double u = double(i)/M, v = double(j)/M;
    double z = fbm(4*u, 4*v, 23, 8, .62);
    alt[j*M+i] = z*2+fbm(u*84, v*84, 16, 6, .62)*.45;
    albedo[j*M+i] = .72+.26*z+.28*fbm(24*u, 24*v, 11, 6, .62);
  }
  for (int k = 0; k<8200; k++) {
    double u = sample()*M, v = sample()*M, rad = 1.+pow(sample(), 16.)*14.5;
    if (k<24) rad = 15+sample()*35;
    double lift = (.18+.4*sample())*sqrt(rad);
    int ext = int(rad*1.5)+1;
    for (int b = -ext; b <= ext; b++) for (int a = -ext; a <= ext; a++) {
      int x = u+a, y = v+b;
      if (x<0 || y<0 || x >= M || y >= M) continue;
      double d = hypot(x-u, y-v)/rad+(hashNoise(x, y, 53)-.5)*.084;
      alt[y*M+x] += lift*(.67*exp(-sq((d-.95)*9))-1.8*exp(-sq(d*1.64)));
      albedo[y*M+x] += max(0., 1.1-d)*.14;
    }
  }

  // Keep a five-pixel margin around the disc for central differences of the height field.
  fd = fopen("luna.raw", "wb");
  if (!fd) return 1;
  for (int j = 0; j<M; j++) for (int i = 0; i<M; i++) {
    double x = (i-M*.5)/(M*.5-5), y = (j-M*.5)/(M*.5-5), r = x*x+y*y;
    if (r >= 1) {pixel(fd, {0, 0, 0}, 0); continue; }
    double z = sqrt(1.-r);
    int p = j*M+i;
    V n = V{x-.84*z*(alt[p+1]-alt[p-1]), y-.84*z*(alt[p+M]-alt[p-M]), z}.unit();
    double light = pow(clamp(n.dot(V{-.77, -.59, .24})), .61);
    double edge = pow(1-z, 4.2);
    V color = V{.021, .074, .177}+V{.96, 1.02, 1.10}*(albedo[p]*light)+V{.25, .52, .89}*(edge*(.41+light));
    pixel(fd, color, clamp((1-r)*130.));
  }
  return finish(fd) ? 0 : 1;
}
