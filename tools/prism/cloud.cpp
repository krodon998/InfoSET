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
int main(){

 FILE *f=fopen("prism/cloud.rgb","wb");
 if(!f)return 1;
 for(int j=0;j<992;j++)for(int i=0;i<896;i++){
  float x=(i-448)/448.f,y=(j-496)/448.f;
  float a=(.79f*x-.61f*y),b=.61f*x+.79f*y;
  float r=sqrtf(a*a+b*b);
  float p=cloud(a*1.43f+21,b*2.22f+.1f);
  float w=cloud(a*1.76f,p*2.6f+b*1.54f);
  float k=b+.65f*p-.19f-.12f*sinf(a*4.f);
  float d=cloud(a*3.75f+p*3.7f,k*4.9f+3.7f*w-1.7f);
  float m=expf(-(k*k*4.9f+r*r*.72f));
  float c=m*powf(max(0.f,d-.19f),2.3f)*5.5f+.23f*expf(-r*r*2.6f);
  float l=clamp(-a*.65f+.52f+.48f*(p-.5f),0.f,1.f);
  float h=powf(c,2.58f),dust=powf(hash(i,j),3)*5.2f,star=powf(hash(i-16,j+64),1250.f)*noise(a*3.f,b*3.f)*210.f;
  float out[3]={6+c*mix(87,24,l)+h*35,15+c*mix(79,109,l)+h*46,38+c*183+h*24};
  for(auto v:out)putc((int)min(255.f,v+dust+star),f);
 }
 return fclose(f)!=0;
}
