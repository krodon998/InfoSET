#include <cmath>
#include <algorithm>
#include <vector>
#include <cstdio>
#include <cstdlib>
#include <omp.h>
using namespace std;
constexpr float tau=6.283185307f;
struct V {
 float x,y,z;
 V operator+(V q) const {return {x+q.x,y+q.y,z+q.z};}
 V operator-(V q) const {return {x-q.x,y-q.y,z-q.z};}
 V operator*(float k) const{return{x*k,y*k,z*k};}
 V operator*(V q) const {return {x*q.x,y*q.y,z*q.z};}
 float dot(V q)const{return x*q.x+y*q.y+z*q.z;}
 V norm()const{return *this*(1/sqrtf(dot(*this)));}
};
struct Side{V n;float h;};
float cut(float x){return min(max(x,0.f),1.f);}
V sky(V v,V p){
 v=(v+p*.21f).norm();
 float b=v.z;
 const V ice={.53f,.91f,1.36f},iris={.64f,.3f,1.44f},silk={1.8f,1.38f,.76f};
 V c={.005f,.008f,.022f};
 c=c+iris*(.012f+.03f*cut(1-b));
 auto strip=[&](V n, V d,float w,float h,V col){
  float x=fabsf(v.dot(n)),y=fabsf(v.dot(d));
  return col*(cut(1.6f-x/w)*cut(1.15f-y/h));
 };
 c=c+strip({.3f,.45f,.84f},{-.89f,.47f,0.f},.176f,.88f,ice*4.2f);
 c=c+strip({-.68f,.72f,.13f},{-.10f,-.23f,.97f},.066f,.69f,silk*1.74f);
 c=c+strip({-.82f,-.22f,-.46f},{.3f,-.96f,0},.019f,.83f,ice*8.2f);
 c=c+strip({.085f,.95f,-.31f},{-.93f,.15f,.2f},.193f,.62f,iris*.23f);
 c=c+strip({.6f,.7f,-.29f},{-.43f,0,.91f},.05f,.91f,ice*1.9f);
 c=c+ice*(1.f/(1.004f-v.dot(V{-.28f,-.72f,.64f}.norm()))*.014f);
 if(v.z<-.4f)c=c+iris*(.018f+max(0.f,-v.z-.7f)*.32f);
 c=c+strip({-.47f,.812f,-.23f},{.52f,.47f,-.6f},.048f,.7f,ice*9.8f);
 c=c+strip({.91f,-.20f,.312f},{.33f,.22f,-.91f},.029f,.96f,iris*4.8f);
 if(v.y>.28f)c=c+V{.9f,1.f,.88f}*(.16f*cut((v.y-.28f)*.72f));
 return c;
}
const V ink={.004f,.007f,.016f};
// 82 convex support planes with a two-sided, half-turn symmetric cut.
struct Prism{
 vector<Side> sides;
 Prism(float angle) {
  for(int d=-1;d<=1;d+=2){
   auto ring=[&](int n, float offset,float theta,float support){
    for(int i=0;i<n;i++) {
     float a=tau*(i+offset)/n,t=theta*tau/360;
     V u={sinf(t)*cosf(a)/.766f,sinf(t)*sinf(a),d*cosf(t)/.606f};
     float len=sqrtf(u.dot(u));
     V m=u*(1.f/len);
     float p=.15f*sinf(2*angle)+.20f,q=angle;
     V x={m.x*cosf(q)+m.z*sinf(q),m.y,m.z*cosf(q)-m.x*sinf(q)};
     V y={x.x,x.y*cosf(p)-x.z*sinf(p),x.z*cosf(p)+x.y*sinf(p)};
     sides.push_back({y,support/len});
    }
   };
   ring(1,0,0,.972f);
   ring(8,.5f,24.f,.996f);
   ring(12,.5f,42.f,.982f);
   ring(12,0,69.f,.99f);
   if(d>0)ring(16,0,90.f,1.03f);
  }
 }
 V trace(float x,float y, bool& hit,float ior) const{
   V o{x,y,3.9f}; V dir{0,0,-1};
   float enter=0,exit=10;int at=0;
   for(int i=0;i<(int)sides.size();i++){
     auto &s=sides[i];
     float z=-s.n.z,dist=s.h-s.n.dot(o);
     if(fabsf(z)<.000001f){if(dist<0)return ink;continue;}
     float k=dist/z;
     if(z>0)exit=min(exit,k);else if(k>enter){enter=k;at=i;}
   }
   if(enter>=exit)return ink;
   hit=true;V n=sides[at].n;
   V p=o+dir*enter;
   float cosi=n.z;
   V reflect=dir+n*2*cosi;
   float fres=.067f+.93f*powf(1.f-cosi,5.f);
   V col=sky(reflect,p)*fres;
   float eta=1.f/ior;
   dir=dir*eta+n*(eta*cosi-sqrtf(1.f-eta*eta*(1.f-cosi*cosi)));
   V trans={1.f-fres,1.f-fres,1.f-fres};
   for(int bounce=0;bounce<7;bounce++){
     float t=10.f;int plane=at;
     for(int i=0;i<(int)sides.size();i++) if(i!=at){
       const Side& s=sides[i];
       float z=dir.dot(s.n);
       if(z<.00001f)continue;
       float dist=s.h-p.dot(s.n);
       if(dist<t*z){t=dist/z;plane=i;}
     }
     if(plane==at)break;
     at=plane;n=sides[at].n;
     p=p+dir*t;
     trans=trans*V{expf(-t*1.033f),expf(-t*.6f),expf(-t*.158f)};
     float ci=cut(dir.dot(n));
     float sin2=(1-ci*ci)*ior*ior;
     if(sin2<1){
       V refr=dir*ior+n*(sqrtf(1-sin2)-ior*ci);
       float f=.067f+.93f*powf(1.f-sqrtf(1-sin2),5.f);
       col=col+trans*(1.f-f)*sky(refr,p);
       trans=trans*f;
       if(trans.z<.08f)break;
     }
     dir=dir-n*(2*ci);
   }
   // Polished girdle and chamfer catches.
   float d=1;
   for(int i=0;i<(int)sides.size();i++)if(i!=at)d=min(d,sides[i].h-p.dot(sides[i].n));
   col=col+V{.57f,.85f,1.f}*powf(cut(1.f-d/.0045f),4.f)*.46f;
   return col+ink;
 }
};
int main(int argc,char**argv){
 if(argc!=4)return 1;
 int frames=atoi(argv[1]),w=atoi(argv[2]),aa=atoi(argv[3]);
 if(frames!=96||w!=288||aa!=2)return 2;
 #pragma omp parallel for schedule(dynamic)
 for(int f=0;f<frames;f++){
  Prism g((f/(float)frames+.055f)*tau*.5f);
  unsigned char *rgba=new unsigned char[w*w*4];
  for(int j=0,k=0;j<w;j++) for(int i=0;i<w;i++){
   V v={0,0,0};int count=0;
   for(int x=0;x<aa;x++)for(int y=0;y<aa;y++){
    bool hit=false;
    const float u=((i+(x+.5f)/aa)-.5f*w)/(w*.477f);
    const float v0=((j+(y+.5f)/aa)-.5f*w)/(w*.477f);
    // Use different ray directions at red, green and blue wavelengths.
    V c=g.trace(u,v0,hit,1.761f);
    if(hit){
      c.x=g.trace(u,v0,hit,1.743f).x;
      c.z=g.trace(u,v0,hit,1.777f).z;
    }
    if(hit){v=v+c;count++;}
   }
   if(count)v=v*(1.f/count);
   auto tone=[](float x){return (int)(255.f*powf(cut(x*1.3f/(x+.63f)),.58f)+.5f);};
   rgba[k++]=tone(v.x);rgba[k++]=tone(v.y);rgba[k++]=tone(v.z);rgba[k++]=int(255.f*count/(aa*aa)+.5f);
  }
  char fn[128];sprintf(fn,"prism/gem%03d.rgba",f);
  auto fp=fopen(fn,"wb");
  if(!fp||fwrite(rgba,4,w*w,fp)!=(size_t)(w*w)||fclose(fp))abort();
  delete []rgba;
 }
}
