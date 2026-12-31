// Offline renderer for the observatory material maps. Run ./rebuild.sh.
// Output is raw RGBA8, including the transparent edge of the ink wash.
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
C white{1,1,1}, silver{.79,.86,1.}, ice{.72,.86,1.08}, warm{1.,.88,.81};
struct Layer { C c; double alpha; };

// Paper sized for a moving, tilted wash. Dye diffuses into the paper at different speeds.
Layer wash(double x,double y){
    double a=f(4*x,4*y,9,.62),b=f(6*x+.72*a,5*y-.51*a,8,.66);
    double c=f(19*x-.43*b,16*y-.47*a,7,.64);
    double band=y+x*.16+.11*sin(x*3)+.12*a-.057*b;
    double d=hypot(.65*x,band/.65) + .04*b+.037*c;
    double depth=sm((.91-d)*5.);
    double veil=gauss((d-.79)*6.)*.56 + .35*gauss((d-.64-.09*b)*18.);
    double v=sm(.5+.31*a+.44*b+.34*c);
    C color=C{.044,.061,.111}+silver*(.12*v+.11*(1-depth)+v*veil*.65)+warm*(.04*gauss(c*4));
    double alpha=sm(10*(1.-d))*.33 + sm(9*(.93-d))*.4 + sm((.87-d)*16.)*.27;
    alpha *= sm(9*(1.-abs(x))) * sm(11*(1.-abs(y)));
    return {color,alpha};
}

// Use the inverse Schwarzschild radius u=1/r. A photon orbit obeys u'' = 3u²/2 - u.
// Integrate along the plane of the ray until it reaches a disk crossing or escapes.
bool trace(double target,double &phi,double &u,double &v) {
    while(phi < target) {
        double h=min(.018,target-phi);
        v+=h*.5*u*(1.5*u-1.);
        u+=v*h;
        v+=h*.5*u*(1.5*u-1.);
        phi+=h;
        if(u<=0.||u>=1.) return false;
    }
    return true;
}
Layer hole(double x,double y) {
    const double critical=sqrt(27.)*.5;
    double r=hypot(x,y),a=atan2(y,x), impact=critical*r*2.69;
    double phi=0, u=0, v=1./impact, flux=0;
    double node=atan2(.169,sin(a));
    for(int i=0;i<3;i++){
        if(!trace(node+i*3.14159265358979,phi,u,v))break;
        double d=1./u;
        if(d>10. || d<2.91) continue;
        double az=atan2(cos(phi),sin(phi)*cos(a));
        double dust=f(10*d,az+3./d,6,.61);
        double lane=.32*gauss(.8*(d-3.51))+.38*gauss(1.3*(d-3.25));
        double stream=f(41*d+2.*dust,sin(az)*2.,5,.62);
        double l=sm((d-2.91)*11.)*sm((9.7-d)/4.)*pow(3./d,2.18);
        double beaming=1.-.46*cos(a);
        flux+=l*(.87+lane+1.05*dust+.57*stream)*beaming*(i==0?1:.83);
    }
    double q=impact/critical;
    double glow=.56*gauss((q-1.04)*3.1)+.31*gauss(y*9.)+.13*gauss((q-1.1)*1.56);
    glow*=sm((q-.89)*9.);
    double ring=1.81*gauss((q-1.)*117)+.62*gauss((q-1.)*28);
    C color=C{.012,.018,.035} + ice*(glow*.65+ring)+silver*(flux*1.55)+warm*(flux*flux*.44);
    double alpha=max(sm((1.27-q)*5.),sm(1.49*flux+glow*1.86));
    return {color,alpha*sm((1.-r)*4.3)};
}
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
   return silver*(b*(.11+light*.94)*(.23+z*.94)) + C{.028,.034,.06};
}

int main(int argc,char**argv) {
    if(argc!=2||argv[1][0]<'0'||argv[1][0]>'2'||argv[1][1]) return 2;
    int k=argv[1][0]-'0';
    int w=k==2?512:1240;
    vector<Layer> image(w*w);
    for(int row=0;row<w;row++)for(int col=0;col<w;col++){
        double x=2.*(col+.5)/w-1,y=2.*(row+.5)/w-1;
        image[row*w+col]=k==0?wash(x,y):k==1?hole(x,y):Layer{lunar(x,y),sm((1.-hypot(x,y))*160.)};
    }
    if(k==0){
        mt19937 rng(73621);
        auto sample=[&](){return double(rng())/rng.max();};
        for(int i=0;i<4600;i++){
            double x=sample()*w,y=sample()*w;
            double rad=.36+.58*sample(), intensity=.11+pow(sample(),5.)*1.84;
            for(int j=max(0,int(y)-6);j<min(w,int(y)+7);j++)
            for(int p=max(0,int(x)-6);p<min(w,int(x)+7);p++){
                double d=hypot(x-p,y-j);
                C &c=image[j*w+p].c;
                c=c+white*(intensity*(gauss(d/rad)+.16*gauss(d/(rad*3.4))));
            }
        }
    }
    for(auto &pixel:image){
        auto c=pixel.c;
        for(double v:{c.r,c.g,c.b}) putchar(int(255*sat(1.-exp(-max(0.,v)*1.4))));
        putchar(int(255*sat(pixel.alpha)));
    }
}
