import bpy, math, random, os, sys, json
from mathutils import Vector, noise
from bpy_extras.object_utils import world_to_camera_view
from math import sin,cos,pi
random.seed(81)
bpy.ops.wm.read_factory_settings(use_empty=True)
s=bpy.context.scene
s.render.engine='CYCLES'
s.cycles.samples=int(os.getenv('SAMPLES','8'));s.cycles.use_denoising=False
s.cycles.max_bounces=5;s.cycles.transparent_max_bounces=5
s.render.resolution_x=900;s.render.resolution_y=1500;s.render.resolution_percentage=int(os.getenv('SCALE','40'))
s.view_settings.view_transform='AgX'
def mat(name,col,rough=.48,metal=0,trans=0,em=0):
 m=bpy.data.materials.new(name);m.use_nodes=True
 p=m.node_tree.nodes.get('Principled BSDF');p.inputs['Base Color'].default_value=(*col,1);p.inputs['Roughness'].default_value=rough;p.inputs['Metallic'].default_value=metal;p.inputs['Transmission Weight'].default_value=trans
 if em:p.inputs['Emission Color'].default_value=(*col,1);p.inputs['Emission Strength'].default_value=em
 return m
def grain(name,lo,hi,scale,rough,bump):
 m=mat(name,lo,rough);n=m.node_tree.nodes;l=m.node_tree.links;bs=n.get('Principled BSDF');tc=n.new('ShaderNodeTexCoord');v=n.new('ShaderNodeVectorMath');v.operation='MULTIPLY';v.inputs[1].default_value=scale;l.new(tc.outputs['Generated'],v.inputs[0]);no=n.new('ShaderNodeTexNoise');no.inputs['Scale'].default_value=3.6;no.inputs['Detail'].default_value=4.2;no.inputs['Distortion'].default_value=.33;l.new(v.outputs[0],no.inputs[0]);r=n.new('ShaderNodeValToRGB');r.color_ramp.elements[0].position=.25;r.color_ramp.elements[0].color=(*lo,1);r.color_ramp.elements[1].position=.72;r.color_ramp.elements[1].color=(*hi,1);l.new(no.outputs[0],r.inputs[0]);l.new(r.outputs[0],bs.inputs['Base Color']);b=n.new('ShaderNodeBump');b.inputs['Strength'].default_value=.22;b.inputs['Distance'].default_value=bump;l.new(no.outputs[0],b.inputs['Height']);l.new(b.outputs[0],bs.inputs['Normal']);return m
wood=grain('Oiled cedar',(.05,.023,.013),(.32,.15,.062),(.4,13,7),.32,.01)
post=grain('End-grain timber',(.029,.015,.009),(.23,.109,.043),(12,12,.6),.42,.029)
stone=grain('Wet granite',(.019,.030,.031),(.21,.22,.177),(2,2,2),.27,.042)
moss=grain('Velvet moss',(.033,.056,.023),(.185,.237,.076),(3,3,3),.81,.039)
water=mat('Cold creek',(.065,.135,.122),.105,.26,.48);wbs=water.node_tree.nodes.get('Principled BSDF');wbs.inputs['IOR'].default_value=1.333
n=water.node_tree.nodes;l=water.node_tree.links;tc=n.new('ShaderNodeTexCoord');v=n.new('ShaderNodeVectorMath');v.operation='MULTIPLY';v.inputs[1].default_value=(1.15,4.0,1.0);l.new(tc.outputs['Object'],v.inputs[0]);no=n.new('ShaderNodeTexNoise');no.inputs['Scale'].default_value=3.4;no.inputs['Detail'].default_value=2.2;l.new(v.outputs[0],no.inputs[0]);b=n.new('ShaderNodeBump');b.inputs['Strength'].default_value=.24;b.inputs['Distance'].default_value=.019;l.new(no.outputs[0],b.inputs['Height']);l.new(b.outputs[0],wbs.inputs['Normal'])
brass=mat('Patinated bronze',(.24,.147,.061),.27,.78);black=mat('Blued steel',(.026,.041,.039),.26,.72);glass=mat('Glass',(.86,.95,.94),.055,0,1);paper=mat('Rag paper',(.77,.69,.53),.75);ink=mat('Graphite',(.12,.122,.107));glow=mat('Lamp filament',(1,.51,.18),.4,0,0,3.7);roof=grain('Standing seam roof',(.056,.072,.067),(.14,.19,.17),(5,.8,2),.30,.009)
def mesh(name,vs,fs,m,smooth=False):
 d=bpy.data.meshes.new(name);d.from_pydata(vs,[],fs);d.materials.append(m);o=bpy.data.objects.new(name,d);s.collection.objects.link(o)
 if smooth:
  for f in d.polygons:f.use_smooth=True
 return o
cubevs=[(a,b,c) for a in (-.5,.5) for b in (-.5,.5) for c in (-.5,.5)]
cubefs=[(0,1,3,2),(4,6,7,5),(0,4,5,1),(2,3,7,6),(0,2,6,4),(1,5,7,3)]
def box(name,pos,size,m,rz=0):
 o=mesh(name,[(a*size[0],b*size[1],c*size[2]) for a,b,c in cubevs],cubefs,m);o.location=pos;o.rotation_euler.z=rz
 if name in ('Desk plank','Frame','Beam','Post'):
  mod=o.modifiers.new('Worked edge','BEVEL');mod.width=.013;mod.segments=2
 return o
def rod(name,a,b,r,m,r2=None,k=10):
 a,b=Vector(a),Vector(b);d=(b-a).normalized();u=d.cross(Vector((0,0,1)) if abs(d.z)<.91 else Vector((0,1,0))).normalized();v=d.cross(u);last=r if r2 is None else r2
 vs=[p+(u*cos(i*2*pi/k)+v*sin(i*2*pi/k))*radius for p,radius in [(a,r),(b,last)] for i in range(k)]
 return mesh(name,vs,[tuple(reversed(range(k))),tuple(range(k,2*k))]+[(i,(i+1)%k,k+(i+1)%k,k+i) for i in range(k)],m,True)
def grid(name,nx,ny,fn,m):
 vs=[fn(i/nx,j/ny) for j in range(ny+1) for i in range(nx+1)];return mesh(name,vs,[(j*(nx+1)+i,j*(nx+1)+i+1,(j+1)*(nx+1)+i+1,(j+1)*(nx+1)+i) for j in range(ny) for i in range(nx)],m,True)
def noise3(x,y,z):return noise.noise_vector(Vector((x,y,z))).x
def bank(y):return .38*sin(y*.27)+.19*sin(y*.65)
def ground(x,y):
 d=abs(x-bank(y));return -.53+max(0,d-1.8)*.52+max(0,d-4)*.27+.32*noise3(x*.55,y*.55,7)+.10*noise3(x*2,y*2,9)
grid('Boulder stream bed',116,190,lambda u,v:(x:=-12+24*u,y:=-12+55*v,ground(x,y)),stone)
grid('Rippling surface',130,260,lambda u,v:(x:=-4+8*u,y:=-11+54*v,.031*noise3(x*2.1,y*3,0)+.015*sin(y*14+x*1.4+3*sin(x*4))),water)
def rock(x,y,z,sc):
 bpy.ops.mesh.primitive_ico_sphere_add(subdivisions=2,radius=1);o=bpy.context.object;o.name='Moss-streaked boulder';o.location=(x,y,z);o.scale=sc;o.rotation_euler.z=random.random()*pi
 o.data.materials.append(stone);o.data.materials.append(moss)
 for a in o.data.vertices:
  a.co*=1+random.uniform(-.135,.135)
 for p in o.data.polygons:
  p.use_smooth=True;p.material_index=int(p.center.z>random.uniform(.21,.60))
for i in range(320):
 y=random.uniform(-9,30);x=bank(y)+random.choice([-1,1])*random.uniform(1.45,5.8);r=random.uniform(.13,.79);rock(x,y,ground(x,y)+.05,(r*1.24,r*.9,r*random.uniform(.62,1)))
# Instanced conifers with irregular, individually tapered branch sprays.
pineM=[mat('Needles '+str(i),c,.78) for i,c in enumerate([(.037,.076,.055),(.066,.115,.070),(.079,.132,.091),(.10,.145,.095)])]
def pine_model(j):
 vs=[];fs=[];mi=[]
 def face(a,b,c,material):i=len(vs);vs.extend([a,b,c]);fs.append((i,i+1,i+2));mi.append(material)
 for i in range(11):
  a=i*2*pi/11;b=(i+1)*2*pi/11;face((cos(a)*.035,sin(a)*.035,0),(cos(b)*.035,sin(b)*.035,0),(0,0,1),4)
 for level in range(24):
  z=.10+.87*level/24;num=random.randrange(7,11);base=random.random()*6.28
  for k in range(num):
   a=base+6.28*k/num+random.uniform(-.22,.22);rr=.27*(1-z)**.71*random.uniform(.67,1.11);u=Vector((cos(a),sin(a),0));v=Vector((-sin(a),cos(a),0));o=Vector((0,0,z));end=o+u*rr;end.z-=rr*.19
   for t in range(9):
    f=t/9;mid=o.lerp(end,f);mid.z-=sin(pi*f)*.034;w=rr*(.26*(1-f)+.035);length=rr*(.28-.15*f)
    for side in [-1,1]:
     tip=mid+u*length+side*v*w+Vector((0,0,-.012*(1-f)))
     face(mid,tip,mid+u*(rr*.16)+Vector((0,0,.018*(1-f))),random.randrange(4))
 p=mesh('Fir stand '+str(j),vs,fs,pineM[0]);p.hide_render=True
 for m in pineM[1:]+[post]:p.data.materials.append(m)
 for f,i in zip(p.data.polygons,mi):f.material_index=i
 return p
pines=[pine_model(i) for i in range(5)]
for i in range(360):
 y=random.uniform(-5,39);side=random.choice([-1,1]);x=side*random.uniform(3.6,27)+bank(y)
 if -2<y<6 and abs(x)<8:continue
 h=random.uniform(2.5,7.4);o=bpy.data.objects.new('Fir',random.choice(pines).data);s.collection.objects.link(o);o.location=(x,y,ground(x,y)-.12);o.scale=(h,h,h);o.rotation_euler.z=random.random()*6.28
# Distant overlapping mountain ridges, atmospheric perspective in the palette.
for j,(depth,height,c) in enumerate([(46,14,(.17,.26,.245)),(57,19,(.245,.325,.33)),(72,27,(.35,.414,.428))]):
 def ridge(u,v):
  x=(u-.5)*125;y=depth+v*12;h=height*(.53+.24*sin(x*.135+j*1.57)+.16*sin(x*.31+j*.5)+.13*noise3(x*.4,1,j));return (x,y,-2+sin(v*pi)*h+noise3(x*.23,v*2,j)*1.3)
 grid('Blue ridge',150,15,ridge,mat('Aerial plane',c))
# Timber-and-glass covered passage spanning the river, slightly angled in plan.
angle=-.54
def P(x,y,z):return (x*cos(angle)-y*sin(angle),4.4+x*sin(angle)+y*cos(angle),z)
def arch(name,x,y,z,w,d,h,m):return box(name,P(x,y,z),(w,d,h),m,angle)
for i in range(63):arch('Deck',-5+i*.16,0,1.49,.15,1.70,.095,wood)
for y in [-.74,.74]:
 arch('Beam',0,y,1.32,10.4,.22,.29,wood);arch('Beam',0,y,3.80,10.5,.17,.23,wood)
 for x in [-4.75,-3.1,-1.46,.18,1.82,3.46,4.95]:
  arch('Post',x,y,2.65,.14,.13,2.3,post);arch('Joint',x,y,3.68,.24,.22,.1,black)
  for dx in [-.33,.33]:rod('Knee brace',P(x,y,3.29),P(x+dx,y,3.70),.055,wood,k=4)
  if abs(x)>2.9:arch('Pier',x,y,.60,.34,.33,1.45,stone)
 arch('Rail',0,y,2.19,10,.07,.085,wood)
 for i in range(65):arch('Baluster',-5+i*.157,y,1.87,.031,.033,.62,post)
for x in [-4.75,-3.1,-1.46,.18,1.82,3.46,4.95]:
 rod('Rafter',P(x,-1.23,3.81),P(x,0,4.22),.085,wood,k=4);rod('Rafter',P(x,0,4.22),P(x,1.23,3.81),.085,wood,k=4)
for sign in [-1,1]:
 mesh('Rain-dark roof',[P(-5.3,0,4.25),P(5.3,0,4.25),P(5.3,sign*1.30,3.84),P(-5.3,sign*1.30,3.84)],[(0,1,2,3)],roof)
 for i in range(44):
  x=-5.28+i*.245;rod('Seam',P(x,0,4.27),P(x,sign*1.30,3.86),.015,roof,k=5)
for x in [-3.14,1.86,3.5]:
 arch('Glazed bay',x+.71,.735,2.96,1.41,.017,1.35,glass)
for x in [-3.1,.18,3.46]:
 rod('Light cable',P(x,0,3.9),P(x,0,3.34),.012,black)
 rod('Pendant',P(x,0,3.29),P(x,0,3.39),.12,brass,.032);rod('Warm pool',P(x,0,3.28),P(x,0,3.29),.099,glow)
# Camera at the writing desk.
camd=bpy.data.cameras.new('Streamside');cam=bpy.data.objects.new('Streamside',camd);s.collection.objects.link(cam);s.camera=cam;cam.location=(0,-8,2.55);cam.rotation_euler=Vector((.025,1,-.098)).to_track_quat('-Z','Y').to_euler();camd.sensor_fit='VERTICAL';camd.sensor_height=32;camd.lens=24
bpy.context.view_layer.update()
def unproject(u,v,z):
 frame=camd.view_frame(scene=s);vec=Vector((max(a.x for a in frame)*(2*u-1),max(a.y for a in frame)*(1-2*v),frame[0].z));direction=cam.matrix_world.to_3x3()@vec;return cam.location+direction*((z-cam.location.z)/direction.z)
def uv(pos):
 v=world_to_camera_view(s,cam,Vector(pos));return [v.x,1-v.y]
# The desktop enters obliquely from the lower left, its free edge keeps the creek visible.
top=1.42
p=unproject(.59,.91,top)
a=-.41
def desk(x,y,z):return (p.x+x*cos(a)-y*sin(a),p.y+x*sin(a)+y*cos(a),z)
for i in range(7):
 pos=desk(-1.15,(i-3)*.166,top-.041);box('Desk plank',pos,(2.3,.163,.082),wood,a)
for x in [-2.15,-.16]:
 for y in [-.38,.38]:box('Post',desk(x,y,.72),(.092,.092,1.37),post,a)
# Wet glazing to the left of the desk, fine brass stop around a frameless pane.
p1=unproject(.13,.87,top);p2=unproject(.22,.77,top)
for pos in [p1,p2]:
 box('Frame',(pos.x,pos.y,2.37),(.045,.045,2.5),post)
pa=p2;pb=p1
mesh('Wet pane',[(pa.x,pa.y,1.13),(pb.x,pb.y,1.13),(pb.x,pb.y,3.63),(pa.x,pa.y,3.63)],[(0,1,2,3)],glass)
# Adjustable brass task lamp with reflector, pivots, cable, unfinished water and drawings.
lp=unproject(.16,.792,top);lx,ly=lp.x,lp.y
rod('Lamp foot',(lx,ly,top),(lx,ly,top+.047),.136,brass,.121,k=40)
base=(lx,ly,top+.05);el=(lx-.14,ly+.06,top+.37);cap=(lx+.084,ly+.14,top+.58)
for dx in [-.014,.014]:
 for aa,bb in [(base,el),(el,cap)]:rod('Articulated arm',(aa[0]+dx,*aa[1:]),(bb[0]+dx,*bb[1:]),.009,brass)
for aa in [base,el,cap]:rod('Pivot',(aa[0]-.027,*aa[1:]),(aa[0]+.027,*aa[1:]),.023,black)
rod('Enamel reflector',cap,(cap[0]+.025,cap[1],cap[2]-.083),.039,black,.111,k=40);q=(cap[0]+.025,cap[1],cap[2]-.085);rod('Warm rim',q,(q[0],q[1],q[2]-.006),.106,glow,k=40)
def light(name,typ,pos,energy,col,size=1):
 d=bpy.data.lights.new(name,typ);o=bpy.data.objects.new(name,d);s.collection.objects.link(o);o.location=pos;d.energy=energy;d.color=col
 if typ=='AREA':d.shape='DISK';d.size=size
 return o
light('Desk practical','POINT',(q[0],q[1],q[2]-.03),2.8,(1,.48,.21)).data.shadow_soft_size=.065
gp=unproject(.34,.82,top);gx,gy=gp.x,gp.y
def lathe(name,x,y,profile,material):
 vs=[(x+r*cos(2*pi*i/64),y+r*sin(2*pi*i/64),z) for r,z in profile for i in range(64)]
 return mesh(name,vs,[(k*64+i,k*64+(i+1)%64,(k+1)*64+(i+1)%64,(k+1)*64+i) for k in range(len(profile)-1) for i in range(64)],material,True)
lathe('Faceted drinking glass',gx,gy,[(.001,top+.002),(.052,top+.002),(.064,top+.153),(.061,top+.154),(.048,top+.015),(.001,top+.015)],glass)
drink=mat('Water in tumbler',(.92,.94,.86),.018,0,1);drink.node_tree.nodes.get('Principled BSDF').inputs['IOR'].default_value=1.333
lathe('Meniscus',gx,gy,[(.001,top+.016),(.048,top+.016),(.055,top+.084),(.053,top+.083),(.001,top+.083)],drink)
# Two lower sheets, pencil, and graphite perspective studies. Top page supplied by the animated renderer.
pp=unproject(.44,.91,top)
for idx in range(2):
 box('Drawing',tuple(pp+Vector((-.064,.025,idx*.003+.003))),(.42,.31,.002),paper,a+.13+idx*.043)
for j in range(8):
 x=pp.x-.20+j*.013;rod('Plan ruling',(x,pp.y-.08,top+.008),(x+.07,pp.y+.042,top+.008),.0007,ink,k=4)
penbase=unproject(.33,.94,top);end=penbase+Vector((.154,.043,.005));rod('Pencil',penbase+Vector((0,0,.009)),end,.0046,brass,k=6);rod('Pencil tip',end,end+Vector((.014,.004,-.003)),.0046,ink,0,k=6)
# Sun strip between the ridges, broad cool ambient overhead.
# Foreground joinery binds both posts into the roof, with a sill and projecting rafters.
rod('Window sill',(pa.x,pa.y,1.20),(pb.x,pb.y,1.20),.034,wood,k=4)
rod('Glazing bar',(pa.x,pa.y,3.57),(pb.x,pb.y,3.57),.044,wood,k=4)
o=unproject(.11,.06,3.63);e=unproject(1.23,-.032,3.63)
rod('Lintel',o,e,.105,wood,k=4)
# Larger upstream glazed reading room and cantilever folded roof, seen between the trees.
arch('Beam',3.48,1.14,1.38,3.65,3.15,.23,wood)
for xx in [1.72,2.55,3.38,4.21,5.04]:
 arch('Post',xx,2.50,2.71,.115,.13,2.65,post)
 arch('Frame',xx,-.31,2.7,.105,.095,2.6,post)
for xx in [2.13,2.96,3.79,4.62]:
 arch('House glass',xx,-.30,2.7,.70,.012,2.40,glass)
 arch('Screen',xx,2.49,2.7,.71,.12,2.30,wood)
arch('House roof',3.41,1.14,4.08,3.82,3.48,.15,roof)
for xx in [2.05,3.55,4.5]:
 arch('Library shelf',xx,1.85,2.02,.68,.29,.055,wood)
 for i in range(5):
  arch('Book',xx-.26+i*.092,1.85,2.21,.07,.18,.31+i*.02,[wood,paper,black][i%3])
# Beech canopy along the top of the view, individual curved leaves and petioles.
leafmat=[mat('Beech leaf',col,.63) for col in [(.045,.073,.036),(.103,.142,.050),(.16,.179,.073),(.075,.117,.062)]]
lv=[];lf=[];li=[]
def spray(a,b):
 a,b=Vector(a),Vector(b);rod('Alder shoot',a,b,.017,post,.004,7)
 for k in range(12):
  o=a.lerp(b,(k+.5)/12)
  for side in [-1,1]:
   end=o+Vector((side*random.uniform(.09,.19),random.uniform(.05,.16),random.uniform(-.16,-.06)))
   rod('Leaf stalk',o,end,.0018,post,k=3)
   for j in range(3):
    tip=end+Vector((side*random.uniform(.06,.16),random.uniform(-.08,.12),random.uniform(-.12,-.01)));mid=end.lerp(tip,.51);v=(tip-end).cross(Vector((.12,.7,1))).normalized()*random.uniform(.023,.05);n=len(lv);lv.extend([end,mid+v,mid+Vector((0,0,.013)),mid-v,tip]);lf.extend([(n,n+1,n+2),(n,n+2,n+3),(n+1,n+4,n+2),(n+2,n+4,n+3)]);li.extend([random.randrange(4)]*4)
for side in [-1,1]:
 for k in range(13):
  far=random.uniform(3.5,6.8);root=Vector((side*3.5,-8+far,2.55+far*random.uniform(.41,.55)));end=Vector((side*random.uniform(.45,1.7),root.y+.38,root.z+random.uniform(-.44,.33)));rod('Alder bough',root,end,.048,post,.014)
  spray(end,end+Vector((-side*.50,.22,-.19)))
canopy=mesh('Rained-on alder leaves',lv,lf,leafmat[0])
for m in leafmat[1:]:canopy.data.materials.append(m)
for f,i in zip(canopy.data.polygons,li):f.material_index=i
# Cow parsley, rushes and reeds grow from the moss at the near waterline.
vv=[];ff=[]
for i in range(1000):
 y=random.uniform(-7,10);x=bank(y)+random.choice([-1,1])*random.uniform(2.35,3.85);z=ground(x,y)+.05
 for j in range(5):
  h=random.uniform(.10,.35);dx=random.uniform(-.12,.12);dy=random.uniform(-.10,.10);k=len(vv);vv.extend([(x-.008,y,z),(x+.008,y,z),(x+dx*.29+.006,y+dy*.33,z+h*.62),(x+dx*.29-.006,y+dy*.33,z+h*.62),(x+dx,y+dy,z+h)]);ff.extend([(k,k+1,k+2,k+3),(k+3,k+2,k+4)])
mesh('Meadow sedge',vv,ff,leafmat[1])

# Additional sets share the worktop, camera lens and physically shaded materials.
place=os.getenv('PLACE','lodge')
if place!='lodge':
 for obj in list(s.objects):
  name=obj.name.split('.')[0]
  if name in {'Deck','Beam','Post','Joint','Knee brace','Pier','Rail','Baluster','Rafter','Rain-dark roof','Seam','Glazed bay','Light cable','Pendant','Warm pool','House glass','Screen','House roof','Library shelf','Book','Moss-streaked boulder','Boulder stream bed','Meadow sedge','Alder shoot','Leaf stalk','Alder bough','Rained-on alder leaves','Fir','Blue ridge','Lintel','Frame','Glazing bar','Window sill','Wet pane'}:
   obj.hide_render=True
 pearl=grain('Limestone',(.27,.24,.19),(.66,.63,.51),(2,4,2),.62,.017)
 pale=mat('Porcelain',(.65,.70,.69),.31)
 zinc=mat('Galvanized graphite',(.075,.118,.127),.23,.68)
 cloth=grain('Upholstery',(.091,.138,.142),(.23,.33,.32),(18,20,14),.8,.001)
 def deck(x,y,z,w,d):
  box('Substructure',(x,y,z-.12),(w,d,.18),post)
  for i in range(max(1,int(d/.18))):
   count=max(1,int(d/.18));box('Plank',(x,y-d/2+(i+.5)*d/count,z),(w,d/count-.009,.055),wood)
 def room(x,y,z,w,d,h,kind=wood):
  deck(x,y,z,w,d);box('Roof',(x,y,z+h),(w+.36,d+.4,.15),kind)
  for side in [-1,1]:
   for t in range(5):
    xx=x-w*.47+w*.94*t/4;yy=y+side*d*.47
    box('Mullion',(xx,yy,z+h/2),(.078,.083,h),zinc)
    if t<4:box('Pane',(xx+w*.1175,yy,z+h/2),(w*.235-.075,.012,h-.10),glass)
 def stairs(x,y,z,num):
  for i in range(num):box('Tread',(x,y+.23*i,z+.14*i),(1.05,.25,.065),wood)
 def seat(x,y,z,rot=0):
  box('Cushion',(x,y,z+.42),(1.08,.64,.16),cloth,rot);box('Seat back',(x,y+.28,z+.74),(1.08,.14,.55),cloth,rot)
  for side in [-1,1]:
   box('Seat foot',(x+side*.44,y,z+.20),(.07,.50,.33),wood)
 def city():
  for i in range(65):
   x=random.uniform(-23,24);y=random.uniform(8,28);h=random.uniform(2.1,8.4);w=random.uniform(1,2.4)
   box('Skyline',(x,y,h*.5-1.8),(w,1.7,h),zinc)
   for j in range(int(h/.64)):box('Window strip',(x,y-.856,j*.62-1.25),(w*.78,.014,.21),[glass,pale,brass][j%3])
 def forest():
  for o in list(s.objects):
   if o.name.startswith(('Fir.','Blue ridge','Moss-streaked boulder','Boulder stream bed','Meadow sedge')):o.hide_render=False
 if place=='tide':
  deck(-1.9,2.4,1.07,3.6,4.3);room(-2.35,3.0,1.16,2.4,2.8,2.45,zinc)
  for x in [-3.5,-.7]:
   for y in [.5,4.3]:rod('Tide pile',(x,y,-.8),(x,y,1.15),.16,post)
  deck(.34,1.1,.78,2.5,.97);rod('Gauge',(1.55,1.25,-.9),(1.55,1.25,2.76),.09,pale)
  for i in range(17):rod('Depth scale',(1.55,1.25,i*.16),(1.55,1.25,i*.16+.043),.094,brass)
  for i in range(16):rod('Aerial',(-2.5,3.1,3.58),(-2.5+cos(i*pi/8)*.82,3.1+sin(i*pi/8)*.82,4.14),.017,brass)
 elif place=='coast':
  room(-1.65,3.0,1.0,4.7,3.0,2.55,pearl);deck(-1.65,.7,.86,5.7,2.1);seat(-2,.6,.93);stairs(.75,-1.1,.18,6)
  for j in range(16):
   rod('Louvers',(-3.80+j*.14,1.56,1.08),(-3.80+j*.14,1.56,3.46),.036,wood,k=4)
 elif place=='duplex':
  room(-1.2,3,.24,5,4,2.5,pearl);room(-2.0,3.45,2.86,3.5,3.55,2.23,pearl);stairs(1.4,-1.3,.30,17);city();seat(-1,1.1,.32);deck(0,-2,.22,5.6,2.4)
 elif place=='villa':
  room(1.04,4.8,.69,5.7,3.4,2.65,pearl);room(-3.55,1.4,.69,2.6,8,2.64,pearl);deck(.2,2.3,.60,6.5,1.15)
  for x in [-2,.0,2]:seat(x,2.3,.65)
  for x in [-2.1,2.6]:box('Pool coping',(x,-1.8,.11),(.28,7.5,.31),pearl)
  for x in [1.7,2.07]:
   rod('Pool ladder',(x,.80,-.3),(x,.80,.71),.026,brass);rod('Pool ladder',(x,.80,.71),(x,1.2,.71),.026,brass)
 elif place in ['garden','glass']:
  forest()
  if place=='garden':
   for i in range(11):rock(-1.3+.36*i,-.5+.3*i,.11,(.37,.30,.13))
   for i in range(40):
    x,y=random.uniform(-2,2.3),random.uniform(-2,5);rod('Lily leaf',(x,y,.095),(x,y,.103),random.uniform(.08,.21),moss,k=18)
   room(-2.85,4.6,.66,2.3,2.3,2.00,wood)
  else:
   for y in [-4.1,-2.15,-.2,1.75,3.7,5.65]:
    for sign in [-1,1]:
     rod('Conservatory frame',(sign*2.29,y,.28),(sign*2.29,y,3.02),.045,zinc);rod('Conservatory frame',(sign*2.29,y,3.02),(0,y,4.29),.045,zinc)
     if y<5:
      mesh('Glass roof',[(sign*2.29,y,3.02),(0,y,4.29),(0,y+1.95,4.29),(sign*2.29,y+1.95,3.02)],[(0,1,2,3)],glass)
   for side in [-1,1]:deck(side*1.86,-.1,.31,.79,9.5)
 elif place=='studio':
  deck(-.3,1,.45,8,11);city()
  for x in [-3.8,-2.5,-1.2,.1,1.4,2.7,4.0]:
   box('Loft frame',(x,5,2.34),(.12,.11,3.65),black);rod('Sawtooth truss',(x,5,4.08),(x,1.8,4.75),.069,zinc)
  for i in range(3):room(-3.0,1.4+i*.9,.49,.78,.78,1.7,wood)
  for i in range(4):
   x=.4+i*.43;rod('Easel leg',(x-.22,1.7,.49),(x+.12,1.9,2.15),.03,wood);box('Stretched canvas',(x,1.86,1.55),(.38,.055,.74),paper)
  seat(-1,-.34,.53)
 elif place=='train':
  forest();deck(0,1,.43,4.0,18)
  for j in range(8):
   y=-5+j*1.53
   for side in [-1,1]:
    box('Carriage rib',(side*1.72,y,2.02),(.13,.13,3),zinc);box('Window', (side*1.72,y+.75,2.28),(.02,1.37,1.72),glass);box('Wainscot',(side*1.72,y+.75,.98),(.12,1.45,1.04),wood)
    seat(side*1.14,y+.42,.51,pi);box('Overhead rack',(side*1.35,y+.75,3.0),(.58,1.49,.055),brass)
  box('Carriage ceiling',(0,1.7,3.62),(3.6,16,.15),pale);box('Door glass',(0,6.91,2.0),(1.37,.04,2.96),glass)
 elif place=='roof':
  deck(0,0,.4,9,9);city();box('Kitchen island',(-1.1,1.9,1.07),(3.1,1.15,1.30),wood);box('Worksurface',(-1.1,1.9,1.76),(3.3,1.3,.085),pearl)
  for i in range(6):
   x=-2.35+i*.45;rod('Planter',(x,2.21,1.81),(x,2.21,2.08),.12,pearl,.15)
   for j in range(9):rod('Herb',(x,2.21,2.08),(x+random.uniform(-.16,.16),2.21+random.uniform(-.1,.1),2.24+random.random()*.18),.03,moss,.008)
  for x in [-3.25,.95]:
   box('Pergola post',(x,2.5,2.2),(.13,.13,3.5),post)
  for i in range(14):box('Pergola slat',(-3.3+i*.33,2.5,3.94),(.13,3.6,.14),wood)

s.world=bpy.data.worlds.new('Clearing sky');s.world.use_nodes=True;n=s.world.node_tree.nodes;l=s.world.node_tree.links;bg=n.get('Background');sky=n.new('ShaderNodeTexSky');sky.sky_type='NISHITA';sky.sun_elevation=.22;sky.sun_rotation=1.66;sky.air_density=1.2;sky.dust_density=1.9;sky.sun_disc=True;sky.sun_size=.013;bg.inputs[1].default_value=.27;l.new(sky.outputs[0],bg.inputs[0])
sv=n.new('ShaderNodeTexCoord');sunvec=n.new('ShaderNodeVectorMath');sunvec.operation='DOT_PRODUCT';direction=Vector((-.105,1,.226)).normalized();sunvec.inputs[1].default_value=direction;l.new(sv.outputs['Generated'],sunvec.inputs[0])
warm=n.new('ShaderNodeValToRGB');r=warm.color_ramp;r.elements[0].position=.93;r.elements[0].color=(0,0,0,1);r.elements[1].position=.9998;r.elements[1].color=(2.0,1.09,.42,1);r.elements.new(.986).color=(.25,.13,.046,1);r.elements.new(.99994).color=(20,13,7,1);l.new(sunvec.outputs['Value'],warm.inputs[0]);mixsky=n.new('ShaderNodeMixRGB');mixsky.blend_type='ADD';mixsky.inputs[0].default_value=1;l.new(sky.outputs[0],mixsky.inputs[1]);l.new(warm.outputs[0],mixsky.inputs[2]);l.new(mixsky.outputs[0],bg.inputs[0])
sun=light('Break through cloud','SUN',(-4,8,10),2.3,(1,.77,.53));sun.rotation_euler=Vector((.56,-.77,-.39)).to_track_quat('-Z','Y').to_euler();sun.data.angle=.075
key=light('Open sky','AREA',(2,-3,6),390,(.72,.85,1),5.5);key.rotation_euler=Vector((-.1,.4,-1)).to_track_quat('-Z','Y').to_euler()
# Fine suspended moisture gathers light across the far bank, clear air around the worktop.
fog=bpy.data.materials.new('Valley mist');fog.use_nodes=True;ns=fog.node_tree.nodes;ls=fog.node_tree.links;ns.remove(ns.get('Principled BSDF'));v=ns.new('ShaderNodeVolumePrincipled');v.inputs['Density'].default_value=.012;v.inputs['Color'].default_value=(.78,.82,.82,1);v.inputs['Anisotropy'].default_value=.38;ls.new(v.outputs[0],ns.get('Material Output').inputs['Volume'])
box('Haze',(0,18,3.8),(65,32,8.5),fog)
# Layout exported in normalized camera space for the in-browser live layer.
anchor=unproject(.455,.89,top+.015)
def sheet(x,y,z):
 aa=-.33;return uv((anchor.x+x*cos(aa)-y*sin(aa),anchor.y+x*sin(aa)+y*cos(aa),anchor.z+z))
coords={k:sheet(x,y,z) for k,x,y,z in [('a',-.20,-.13,0),('b',.20,-.13,0),('c',.20,.13,0),('d',-.20,.13,0),('lift',.20,.13,.12)]}
open('layout.json','w').write(json.dumps(coords))
s.render.filepath=os.path.abspath(os.getenv('OUT','lodge-draft.jpg'));s.render.image_settings.file_format='JPEG';s.render.image_settings.quality=96
bpy.ops.render.render(write_still=True)
