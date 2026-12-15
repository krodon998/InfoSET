// c++ -std=c++17 -O3 scene.cpp -o scene
// ./scene | convert - -quality 92 orbit_aurora.webp
// ./scene ball | convert - -quality 96 orbit_fresnel.webp
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <vector>
#include <random>
using namespace std;
struct V{double a,b,c;
 V operator*(double d)const{return {a*d,b*d,c*d};}
 V operator+(V d)const{return {a+d.a,b+d.b,c+d.c};}
};
const V white={1,1,1},azure={.15,.42,1.0},ice={.47,.84,1},purple={.47,.23,.82},peach={1,.72,.46};
double sq(double x){return x*x;}
double rnd(int i,int j){
 uint32_t x=i*0x9927068bu+j*0xD1B54A35u;x^=x>>16;x*=0x7feb352du;x^=x>>15;x*=0x846ca68bu;x^=x>>16;return double(x)/4294967296.;
}
double noise(double x,double y){
 int i=floor(x),j=floor(y);double a=x-i,b=y-j;a=a*a*(3-2*a);b=b*b*(3-2*b);
 return (1-a)*((1-b)*rnd(i,j)+b*rnd(i,j+1))+a*((1-b)*rnd(i+1,j)+b*rnd(i+1,j+1));}
double fbm(double x,double y,int n=8){
 double v=0,p=.53;
 for(int i=0;i<n;i++){
 v+=p*(noise(x,y)-.5);p*=.54;
 double z=x*1.58+y*1.28+53;y=y*1.58-x*1.28-13;x=z;
 }
 return v;
}
double g(double v,double d){return exp(-sq(v/d));}
V space(double x,double y){
 double n=fbm(3.5*x,3.5*y);
 double u=fbm(x*4.5+2*n,y*5+n),v=fbm(4*x+u,8*y+2*u);
 double band=y+.45*x-.042+.19*n+.25*u+.15*v+.105*sin(5*x+u*1.1);
 double d=g(band,.17),threads=fbm(33*x+4*v,55*band+u*3);
 double t=fbm(5*x+2.5*u,7*y+5*v+n*4,9);
 double brightness=g(band,.64)*(.19+.18*u+.17*n)+d*(.24+.48*u+.58*v+t*.52);
 brightness=clamp(brightness,0.,1.);
 double ridges=d*(.07+max(.0,1.05*t+.7*threads+v*.6)+.07*g(t,.032))*1.25;
 double fine=g(band,.31)*(.33*v+u*.35+threads*.24+t*.27);
 double warmth=clamp(.35+.5*sin(u*6+x*5-y*2)+.6*v,0.,1.);
 double glow=g(band,.058)*g(x-.27,.48);
 return V{.017,.033,.094}+V{.067,.154,.39}*(1+.58*t)*g(y,.69)+
 (V{.102,.38,.67}*(1-warmth)+V{.414,.15,.65}*warmth)*brightness+
 (ice*(1-warmth)+V{.78,.52,1}*warmth)*(ridges*.86+fine*.65)+
 (peach*.46+white*.54)*glow*(.21+.5*t);
}
// Edge fibres and two angled halftone screens in a wash of wet cobalt and silver ink.
V print(double x,double y) {
 V c=space(x,y);
 double n=fbm(x*4+5,y*3+2);
 double curl=fbm(x*8+n*4,y*10+n*2);
 double pigment=fbm(x*45+3*curl,y*57+7*n,5);
 double edge=abs(y+.34*x+.095*sin(x*4+1.4)+.19*n+.23*curl+.043*pigment);
 double at=edge-.355;
 double wash=g(at,.128)*(.72+.30*n+.60*curl+.21*pigment);
 double dry=g(at+.018,.03)*(.35+.85*pigment+.32*n);
 double spread=g(at-.11,.17);
 auto plate=[&](double a,double density,double value) {
    double u=density*(x*cos(a)+y*sin(a)),v=density*(y*cos(a)-x*sin(a));
    return clamp((value-hypot(u-round(u),v-round(v)))*13+.5,0.,1.);
 };
 double dots=plate(.36,75,.085+.27*spread);
 double speckle=plate(-.71,147,.17+.28*wash);
 V cool={.37,.66,1},silver={.75,.89,1};
 c=c*(1-.33*spread);
 c=c+(cool*.38+silver*.22)*wash+silver*(.41*dry);
 c=c*(1.-(.18+.24*wash)*speckle*spread);
 c=c+silver*((.32*spread+.079)*dots);
 return c;
}
V planet(double x,double y){
 double m=x*x+y*y,r=min(1.,sqrt(m)), z=sqrt(1-r*r), a=atan2(y,x);
 double sheen=.5+.5*cos(3*a+z*8);
 // Orthographic ray (0,0,-1), unit sphere normal (x,y,z).
 // Snell: T = I / n + (z / n - k) N. Second intersection N + 2 k T.
 auto rear=[&](double n){
    double k=sqrt(1.-(1.-z*z)/(n*n));
    return 1.+2.*k*(z/n-k);
 };
 double d=.25+.72*rear(1.485);
 auto colour=[&](double n){
    double scale=rear(n);
    return space(x*scale*.75+.05,y*scale*.75-.08);
 };
 V transmission={colour(1.462).a,colour(1.485).b,colour(1.514).c};
 double X=(x*.82-y*.56)*d,Y=(y*.82+x*.56)*d;
 double f=fbm(4*X,4*Y), eddy=fbm(7*X+f*3,6*Y+f*2),gas=fbm(19*X+eddy*4,20*Y+f*7);
 double lane=Y-.052+.14*sin(3*X+.4)+f*.19+eddy*.185+gas*.04;
 double glimmer=g(lane,.078)*(.33+.78*gas+eddy*1.2);
 double t=clamp(.48+.37*cos(6*eddy+Y*7)+.18*f,0.,1.);
 double amount=clamp(.32+f*.59+eddy*.62+gas*.48,.0,1.);
 V color=V{.019,.049,.154}+V{.06,.19,.43}*(1-r*.61);
 color=color+(V{.07,.42,.88}*(1-t)+V{.51,.25,.65}*t)*(amount*.94+g(lane,.27)*.38)+
 (ice*.6+white*.4)*max(0.,glimmer)+V{.65,.74,.98}*(g(lane,.024)*(.13+gas*.66));
 double D=x*(-.53)+y*(-.65)+z*.545;
 color=color*clamp(.55+D*.65,.15,1.1);
 double fresnel=.038+.962*pow(1-z,5);
 color=color*.82+transmission*((1.-fresnel)*.72);
 color=color+V{.26,.55,.98}*(fresnel*.75+pow(1-z,1.35)*.47);
 double trans=fbm(x*7+2*eddy,y*7+4*gas);
 color=color+azure*(g(z-.43,.23)*.67)+ice*(g(z-.52,.072)*(.28+.23*trans)*(.5-.4*sin(a*3+.6)));
 color=color+(V{.5,.92,1}*(1-t)+peach*t)*g(z-.29,.046)*(.28+.46*sheen);
 color=color+white*g(r-.994,.009)*(.36+.54*sheen);
 double U=x*.81-y*.59,W=y*.81+x*.59;
 color=color+ice*(.53*g(U+.15,.48)*g(W+.612+.48*U*U,.19));
 color=color+white*(.62*g(U-.08,.38)*g(W+.716+.51*U*U,.038));
 color=color+white*(.46*g(U-.44,.095)*g(W+.69+.48*U*U,.016));
 color=color+V{.93,.54,.92}*(.32*g(U-.17,.32)*g(W-.76-.17*U*U,.08));
 color=color+ice*(.40*g(U+.63,.094)*g(W-.41,.19));
 return color;
}
int main(int argc,char**argv){
 bool ball=argc>1;int w=ball?672:960,h=ball?w:1560;
 vector<V> data(w*h);
 for(int j=0;j<h;j++)for(int i=0;i<w;i++){
  double x=(i+.5-w/2.)/w,y=(j+.5-h/2.)/w;
  V c=ball?planet(x*2,y*2):print(x,y);
  data[i+j*w]=c+white*((rnd(i,j)-.5)*.022);
 }
 mt19937 gen(94770);uniform_real_distribution<double> uni(0,1);
 auto R=[&](){return uni(gen);};
 for(int k=0;k<(ball?2100:7400);k++){
  double x=R(), y=R();
  if(ball&&sq(x-.5)+sq(y-.5)>.18)continue;
  int i=int(x*w),j=int(y*h);
  double p=R(),v=.05+pow(p,8)*.65,rad=.49+.74*pow(p,9);
  V tint=(R()<.19?peach:ice)*.64+white*.36;
  if(R()<(ball?.006:.0028)){rad*=1.45;v*=1.5;}
  int s=ceil(rad*8);
  for(int a=-s;a<=s;a++)for(int b=-s;b<=s;b++){
    int u=i+a,l=j+b;if(u<0||u>=w||l<0||l>=h)continue;
    double d=hypot(x*w-u,y*h-l);
    data[u+l*w]=data[u+l*w]+tint*(v*(g(d,rad)+.165*g(d,rad*3.8))*(ball?.85:1.14));
  }
 }
 printf("P6\n%d %d\n255\n",w,h);
 for(auto c:data)for(auto f:{c.a,c.b,c.c})putchar(int(clamp(f,0.,1.)*255+.5));
}
