import sys,glob
from PIL import Image, ImageDraw
files=sorted(sys.argv[3:]) ; out=sys.argv[1]; cols=int(sys.argv[2])
ims=[Image.open(f).convert('RGB') for f in files]
w=260; h=int(ims[0].height*w/ims[0].width)
rows=(len(ims)+cols-1)//cols
S=Image.new('RGB',(cols*w,rows*(h+16)),'white'); d=ImageDraw.Draw(S)
for i,(f,im) in enumerate(zip(files,ims)):
    x=(i%cols)*w; y=(i//cols)*(h+16)
    S.paste(im.resize((w,h),Image.LANCZOS),(x,y+16)); d.text((x+3,y+2),f.split('/')[-1][:40],fill='black')
S.save(out,quality=85)
