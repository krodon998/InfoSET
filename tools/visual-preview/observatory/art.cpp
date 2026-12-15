// Offline renderer for the six observatory material maps. Run ./rebuild.sh.
// Output is raw RGB8, except the mountain silhouette which includes an alpha channel.
// The seed and every density field are independent of the user's data.
#include <cmath>
#include <algorithm>
#include <cstdint>
#include <random>
#include <vector>
#include <cstdio>
using namespace std;

double sat(double x){return clamp(x,0.,1.);}
double sm(double x){x=sat(x);return x*x*(3-2*x);}
double gauss(double x){return exp(-x*x);}
double phash(int x,int y) {
    uint32_t k=(uint32_t)x*0x85ebca6bu + (uint32_t)y*0xc2b2ae35u;
    k^=k>>16;k*=0x7feb352d;k^=k>>15;k*=0x846ca68b;k^=k>>16;
    return k/2147483648.-1.;
}
double lerp(double a,double b,double x){return a+(b-a)*x;}
double n(double x,double y){
    int i=floor(x),j=floor(y);double a=sm(x-i),b=sm(y-j);
    return lerp(lerp(phash(i,j),phash(i+1,j),a),lerp(phash(i,j+1),phash(i+1,j+1),a),b);
}
double f(double u,double v,int count=7,double falloff=.55){
    double y=0,h=.65;
    for(int i=0;i<count;i++){
        y+=n(u,v)*h;
        double t=u*1.66-v*1.22+5;v=v*1.66+u*1.22+9;u=t;h*=falloff;
    }
    return y;
}
struct C{
    double r,g,b;
    C operator*(double a)const{return {r*a,g*a,b*a};}
    C operator+(C a)const{return {r+a.r,g+a.g,b+a.b};}
    C operator*(C a)const{return {r*a.r,g*a.g,b*a.b};}
};
C white{1,1,1},ice{.42,.86,1.3},gold{1.25,.87,.57},blue{.125,.41,1.03},mint{.24,1,.96},pink{1.4,.56,.95},violet{.54,.32,1};

// Interstellar dust. Domain-warped noise modulates emission and absorption.
C neb(double x,double y) {
   double r=hypot(x,y);
   double u=x*.8-y*.6,v=y*.8+x*.6;
   double wave=f(u*3,v*2+3), smoke=f(x*3+9,y*3);
   double a=f(5*x+.39*wave,6*y+.55*smoke,9,.64),b=f(7*x+2+.89*a,8*y-.91*wave,8,.64);
   double h=f(15*x+1.2*b+8,15*y+.8*a,7,.66),e=f(13*x+b,14*y+1.25*h,8,.72);
   double s=v+.15*sin(5*u+.2)+wave*.16+.057*a;
   double band=gauss((s-.04*smoke-b*.15)*2.6);
   double t=gauss((s*.9+.05*h+b*.09)*9)*.7+.33*gauss(b*5+a*3);
   double lit=band*(.32+.73*t)*pow(sat(.52+.38*a+.28*b+.18*h+.14*e),2.2);
   double extinction=sm(.48+a*.68-.8*h+e*.62);
   double halo=gauss((r-.6-.23*b)*9)*gauss((u-.1)*1.4);
   double lace=gauss((abs(b)+.2*h-.08*e)*22);
   C dust=blue*(.43+sm(.62+1.2*h)) + violet*.28+pink*(.78*sm(2*wave));
   dust=dust*(.32+extinction)+ice*(.23+.46*lace);
   C c=C{.006,.017,.052} + blue*(.051+.04*e)+ violet*sm(1.35*b+.6*a)*.2+ blue*(band*(.12+.04*a)) + dust*(lit*2.6+halo*.11*(.6+e)) +gold*(band*.37*sat(a+h+e*.7)*t);
   return c*(1.-.65*sm(r-0.4)) + ice*(.06*gauss((x+.53)*1.6)*gauss((y-.12)*2.3));
}

// Globe. Sample the dust through a spherical lens and add highlights.
C optics(double x,double y) {
    double r=hypot(x,y),a=atan2(y,x);
    double h=sqrt(sat(1-r*r)),w=sin(3*a+3*r+.8),t=f(2*x,2*y+3);
    double disp=1.+.21*w-.32*h;
    double U=x*disp+.025*t,V=y*disp;
    C c=neb(U,V)*.72 + ice*(.06*h)+blue*(.18*gauss((r-.73)*8));
    double b=f(3*x-4,5*y);
    double ring=gauss((r-.67-.12*sin(a*2+.2)-.074*t-.056*b)*23.);
    double orbit=gauss((r-.61+.07*cos(a*4+.6)+.022*b-.1*t)*87);
    c=c+ice*(ring*.46+orbit*.64)*(.67+.32*sin(a*9.));
    double flare=gauss((r-.9+.052*sin(3*a+.86))*33);
    double streak=(.5+.5*sin(5*a+.6))*(.73+.27*cos(18*a));
    c=c+blue*(flare*streak*1.72)+white*(flare*pow(streak,3.)*2.1);
    c=c+blue*(gauss((r-.972)*21)*.34)+white*(gauss((r-.994)*220)*1.8);
    c=c+ice*(gauss((r-.952)*74)*(.6+.6*sin(2*a)))+gold*(gauss((r-.971)*119)*(.63+.57*sin(4*a)));
    c=c+white*(gauss((y+.47+x*.72)*14.)*gauss((x+.26)*4.)*.56);
    return c+ice*(.27*gauss((r-.61)*13.)*gauss((a-2.54)*5.));
}

// Mountain horizon. Depth and local slope determine the snow line.
C land(double x,double y){
    double far=.3*cos(x*9.8)+.56*f(3*x,8.1,8,.6)+.18*f(16*x,4.2,6,.6);
    C sky=blue*(.2+.47*gauss((y-.15)*2.9)) + pink*(.17*gauss((y-.1)*7))+C{.014,.035,.073};
    double snow=f(7*x,3*y+4,8,.62);
    for(int i=0;i<3;i++){
        double layer=far*(.59-.08*i)+.3*i+.06;
        double rock=1.02*f(6*x+4*i,1.3*y,8,.59)+f(25*x,5*y+i,6,.54)*.2;
        double hh=layer+.16*rock+.07*snow;
        if(y>hh){
            double l=sm((rock*.96+.64*snow-.15-i*.14+(hh-y)*2)*3.7+.62);
            sky=C{.015,.041,.1}*(.89-i*.28)+ice*(.17-.058*i)+C{.45,.62,.88}*(l*(.71-.21*i)) + violet*l*.09;
        }
    }
    return sky;
}

// Aurora. Superimpose five emissive folds.
C pole(double x,double y){
   C c{.001,.002,.006};
   for(int j=0;j<5;j++){
      double b=x*.85-y*.3+j*3.88;
      double e=.07*f(4*b,3.2*j)+.033*f(9*b,5.88+j);
      double w=.24*sin(b*5.7+j)+.21*cos(b*3.9-.8*j)+.1*sin(b*12)+e;
      double h=(.38+w+.015*j-y);
      double rays= .47+.32*f(191*b,9.28+j,3)+.32*f(34*b,6.1+j)+.47*f(8*b,j*4.1);
      double bright=pow(sat(rays),1.4);
      double k=sm(h*46+1.45)*exp(-abs(h)*3.6)*(.51+.49*sin(5*b+.35*j));
      C color=mint*(.73+.3*sin(j)) +blue*(.35+.12*cos(13*b))+C{.11,.43,.03}*cos(2*b+2.7*j);
      color=color*(1-sm(h*2.9)) + violet*sm(h*2.9);
      c=c+color*(k*(.32+1.45*bright)) + ice*gauss(h*36)*bright*.14;
   }
   return c*sm((1-y)*5.)*sm((1+y)*4.);
}

// Moon. Project five scales of craters onto a hemisphere.
C lunar(double x,double y){
   double r=hypot(x,y),z=sqrt(sat(1-r*r));
   double u=x/(.75+.25*z),v=y/(.75+.25*z);
   double m=f(u*2+5,v*2+8,6,.62),g=f(u*64+5,v*82,5,.73);
   double b=.68+sm(1.-m*4.5-g*.71)*.42+g*.26;
   for(int l=0;l<5;l++){
        double d=5*pow(2.,l),X=u*d,Y=v*d;
        for(int i=floor(X)-1;i<=floor(X)+1;i++)for(int j=floor(Y)-1;j<=floor(Y)+1;j++){
            double dx=X-(i+phash(i,j)*.31+.53),dy=Y-(j+phash(j,i)*.35+.49);
            double k=phash(i*43,j*7+7);
            double q=sqrt(dx*dx+dy*dy)/(.039+.15*(k+1.));
            double h=gauss((q-1.)*6.)-.81*gauss((q-.75)*5.);
            b+=h*(dx*2.2-dy*.96)+gauss(q)*(-.19);
        }
   }
   double light=sm(-.69*x+.30*y+.32*z+.51);
   C tint=lerp(0.,1.,light)>.82?gold*sm((light-.83)*5.4)+C{.94,.27,.06}*(1-sm((light-.83)*5.4)):C{.98,.31,.098};
   return tint*(b*(.17+light*.81)*(.18+z*.87)) + C{.28,.06,.21}*(.34+.11*g);
}

// Corona. Vary radial decay and the length of the emerging rays.
C flare(double x,double y){
  double d=hypot(x,y),a=atan2(y,x);
  double corona=f(cos(a)*13,sin(a)*13+d*3,7,.61);
  double e=f(x*14+d*corona*.36,y*14-d*.3,8,.74);
  double ray=sin(73*a)+cos(117*a+.6)+.7*cos(256*a)+sin(34*a);
  double light=exp(-d*5.)*(2.5+.24*ray+.46*corona+.46*e)+.94*gauss((d-.26)*7.)*(.56+.52*e+corona*.41);
  return white*sm((1-d)*3.)*(light+.38*gauss((d-.23)*26.));
}
int main(int argc,char** argv){
  if (argc != 2 || argv[1][0] < '0' || argv[1][0] > '5' || argv[1][1]) {
      fputs("Expected one texture number in 0..5\n", stderr);
      return 2;
  }
  int idx=argv[1][0] - '0',N=idx==0?1220:idx==1?624:idx==2?1080:idx==3?960:512;
  int M=idx==3?320:idx==2?754:N;
  vector<C> img(N*M);
  for(int y=0;y<M;y++)for(int x=0;x<N;x++){
    double u=2.*(x+.5)/N-1,v=2.*(y+.5)/M-1;
    C c=idx==0?neb(u,v):idx==1?optics(u,v):idx==2?pole(u,v):idx==3?land(u,v):idx==4?lunar(u,v):flare(u,v);
    img[y*N+x]=c;
  }
  mt19937 gen(4587);
  auto rand=[&](){return double(gen())/gen.max();};
  if(idx<2)for(int j=0;j<(idx==1?3400:14800);j++){
    double X=rand()*N,Y=rand()*M;
    double z=pow(rand(),14);
    double r=.33+.41*z+.48*rand(),br=(.08+.89*pow(rand(),2.7))*(1.+z*.56);
    C ink=rand()<.2?gold:ice;
    for(int yy=max(0,int(Y)-12);yy<min(M,int(Y)+13);yy++)
    for(int xx=max(0,int(X)-12);xx<min(N,int(X)+13);xx++){
       double d=hypot(xx-X,yy-Y);
       img[yy*N+xx]=img[yy*N+xx]+(white*gauss(d/r)+ink*(gauss(d/(2*r))*.36+gauss(d/(6*r))*.16*z))*br;
    }
  }
  for(int i=0;i<int(img.size());i++){
    auto c=img[i];
    for(double v:{c.r,c.g,c.b}) putchar(int(255*sat(1.-exp(-max(0.,v)*1.08))));
    if(idx==3){
        double y=(i/N+.5)/M;
        putchar(int(255*sm(y*2.32)));
    }
  }
}
