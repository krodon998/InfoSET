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
// A single spinning body. Cache the banded fluid field on the sphere first so that
// material coordinates, including small eddies, remain stable through the turn.
constexpr int W=2048,H=768;
constexpr float pi=3.14159265f;
float mapY[H][W],opalescence[H][W];
void bands(int i,int j) {
    float u=i*(2*pi/W), v=j*(2.f/H)-1;
    float x=cosf(u),z=sinf(u);
    float offset=cloud(x*4+z,v*9-z*2);
    float curl=cloud(x*4+v*3+3*z,v*7+offset*2+x*2);
    float a=x*4.5f+2.3f*z+.54f*curl;
    float b=v*23.f+offset*.78f+curl*1.43f+sin(v*42+z)*.21f;
    float marble=cloud(3.f*a,2.4f*b);
    float wind=cloud(3.f*x-z,.51f*b+marble*.62f);
    float latitude=b+.45f*marble+.61f*wind;
    float thread=.5f+.5f*sin(latitude*23+curl*1.3f);
    float streaks=.5f+.5f*cos(latitude*4.2f+marble*2.f);
    float plume=cloud(a*1.61f+wind,latitude*8);
    float h=(wind-.5f)*.68f+(streaks-.5f)*.147f+(plume-.5f)*.49f+(thread-.5f)*.072f;
    mapY[j][i]=h+.078f*sin(1.9f*b);
    opalescence[j][i]=.5f+.5f*cos(latitude*1.32f+z*.82f);
}
float sample(float (&field)[H][W],float u,float v) {
    int i=(int)floor(u), j=(int)v;
    float fx=u-i,fy=v-j;
    int i0=i&(W-1),i1=(i+1)&(W-1);
    return mix(mix(field[j][i0],field[j][i1],fx),mix(field[j+1][i0],field[j+1][i1],fx),fy);
}
void pixel(float x,float y,float angle,float* rgb){
    float z=sqrt(max(0.f,1-x*x-y*y));
    float u=atan2(x,.99156f*z-.12963f*y)+angle;
    float v=.99156f*y+.12963f*z;
    float mapU=u*W/(2*pi),mapV=clamp((v+1)*.5f*(H-2),0.f,float(H-2));
    float h=sample(mapY,mapU,mapV);
    float pearl=sample(opalescence,mapU,mapV);
    // Cool dusk, warm key from upper left. The narrow caustic follows the dark limb.
    float incidence=-.555f*x-.698f*y+.411f*z;
    float soft=clamp((incidence+.205f)*.89f,0.f,1.f);
    float halfLight=sqrt(soft);
    float fresnel=pow(1-z,2.31f);
    float bounce=exp(-180.f*(z-.37f)*(z-.37f))*max(0.f,.6f*x+.78f*y);
    float caustic=exp(-17.f*(z-.39f)*(z-.39f))*max(0.f,.73f*x+.68f*y);
    float reflection=pow(max(0.f,-.289f*x-.41f*y+.866f*z),65.f);
    float ridge=pow(max(0.f,-.513f*x-.739f*y+.437f*z),36.f);
    float chroma=cos((1-z)*14-h*3.6f+sin(u)*.65f);
    float dust=clamp(h,-.45f,.45f)*(105+60*soft);
    float hot=reflection*83+98*ridge+fresnel*138+dust+bounce*58;
    float shade=39.f+161*halfLight+hot;
    rgb[0]=shade+pearl*23+caustic*91+chroma*9;
    rgb[1]=shade+9+pearl*6+caustic*88;
    rgb[2]=shade+37-pearl*12+caustic*99-chroma*13;
}
int main(int argc,char** argv){
    int frames=argc>1?atoi(argv[1]):48, w=304;
    #pragma omp parallel for
    for(int j=0;j<H;j++) for(int i=0;i<W;i++)bands(i,j);
    #pragma omp parallel for
    for(int f=0;f<frames;f++){
        char filename[64];sprintf(filename,"pearl_%02d.rgba",f);
        FILE *file=fopen(filename,"wb");
        if(!file)abort();
        for(int j=0;j<w;j++) for(int i=0;i<w;i++){
            float rgb[3]={};int samples=0;
            for(int q=0;q<4;q++){
                float x=(i+.25f+.5f*(q%2)-w*.5f)/(w*.5f-1);
                float y=(j+.25f+.5f*(q/2)-w*.5f)/(w*.5f-1);
                if(x*x+y*y>1)continue;
                float c[3];pixel(x,y,2*pi*f/frames,c);
                for(int k=0;k<3;k++)rgb[k]+=clamp(c[k],0.f,255.f);
                ++samples;
            }
            for(float c:rgb)putc(int(c/max(1,samples)+.5f),file);
            putc(255*samples/4,file);
        }
        if(fclose(file))abort();
    }
}
