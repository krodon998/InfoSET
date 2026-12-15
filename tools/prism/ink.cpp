#include <cmath>
#include <algorithm>
#include <cstdio>
using namespace std;
float hash(int x,int y) {
    unsigned int h=(x*23944211U)^(y*83672221U);h*=27699551U;h^=h>>15;h*=4129844211U;h^=h>>16;
    return h*(1.f/4294967296.f);
}
float mix(float a,float b,float t){return a+(b-a)*t;}
float noise(float x,float y){
 int i=floorf(x),j=floorf(y);float a=x-i,b=y-j;
 a=a*a*(3-2*a);b=b*b*(3-2*b);
 return mix(mix(hash(i,j),hash(i+1,j),a),mix(hash(i,j+1),hash(i+1,j+1),a),b);
}
float cloud(float x,float y){
 float c=0,amp=.44f;
 for(int i=0;i<8;i++){
   c+=noise(x,y)*amp;float ny=1.6f*y-1.34f*x+11.2f;x=1.34f*y+1.6f*x-3.1f;y=ny;amp*=.568f;
 }
 return c;
}
float fade(float lo,float hi,float x){
 float t=clamp((x-lo)/(hi-lo),0.f,1.f);
 return t*t*(3-2*t);
}
int main(){
 FILE *f=fopen("prism/ink.rgb","wb");
 if(!f)return 1;
 for(int j=0;j<768;j++)for(int i=0;i<768;i++){
  float x=(i-384)/384.f,y=(j-384)/384.f,r=sqrtf(x*x+y*y);
  float a=atan2f(y,x)+3.6f*expf(-r*2.f);
  float u=cosf(a)*r,v=sinf(a)*r;
  float p=cloud(u*1.68f-7.5f,v*1.48f+7.3f);
  float q=cloud(u*2.72f+p*1.28f,v*2.43f+p*.82f-11.f);
  float k=cloud(u*3.91f+3.2f*q,v*3.72f+1.96f*p-3.3f*q);
  float veins=cloud(k*7.33f+.32f+u*7.23f,v*7.7f-.8f*7.72f*p+q*4.3f);
  float b=.31f*sin(a*2+.39f)*r+.27f*v+(k-.5f)*.67f+.58f*(p-.4f)+.26f*(veins-.52f);
  float wave=fade(-.11f,.12f,b)*.23f+fade(-.023f,.038f,b)*.57f+.2f*fade(-.54f,.29f,b);
  float diffusion=.11f*fade(.04f,.0f,fabsf(.027f+b))+.09f*fade(.012f,0.f,fabsf(b+.041f));
  float c[3]={mix(7.f,222.f,wave),mix(19.f,237.f,wave),mix(51.f,253.f,wave)};
  float texture=30.f*(k-.48f)+55.f*(q-.46f)+29.f*(veins-.5f);
  // Perspective folds, printed dots and stars are mapped before the camera projection.
  float tx=i*.78f-j*.62f,ty=i*.62f+j*.78f;
  float pitch=6.8f;
  float col=tx+12.f*sinf(y*3+u*5);
  float row=ty+7.f*cosf(u*8+v*3);
  float px=remainderf(col,pitch),py=remainderf(row,pitch);
  float net=sqrtf(px*px+py*py);
  float coverage=fade(2.5f,.35f,net)*(.18f+.74f*fade(.34f,.68f,k))*(.35f+.65f*fade(.21f,.91f,r));
  float dust=(hash(i,j)-.5f)*10.4f;
  float point=(1.f-wave)*powf(hash(i-16,j+64),690.f)*noise(a*3.f,r*3.f)*320.f;
  for(int n=0;n<3;n++){
   float tone=c[n]+texture+diffusion*(n+2)*126.f+(n-1)*10.f*(1-wave);
   float dotColor=wave>.43f?9.f+22.f*n:178.f+32.f*n;
   float out=mix(tone,dotColor,.46f*coverage)+dust+point;
   putc((int)clamp(out,0.f,255.f),f);
  }
 }
 return fclose(f)!=0;
}
