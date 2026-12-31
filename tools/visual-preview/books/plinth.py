"""Blender 4.3. Render the isolated, bevelled optical-glass rail for the spine-only layout.
blender -b -t 3 -P tools/visual-preview/books/plinth.py -- /tmp/rail.png
"""
import bpy,sys,math
from mathutils import Vector
bpy.ops.wm.read_factory_settings(use_empty=True)
s=bpy.context.scene
s.render.engine='CYCLES'
s.cycles.samples=42
s.cycles.max_bounces=10
s.cycles.transparent_max_bounces=8
s.cycles.use_denoising=False
s.render.film_transparent=True
s.render.resolution_x=1500
s.render.resolution_y=190
s.render.resolution_percentage=100
s.render.image_settings.file_format="PNG"
s.render.image_settings.color_mode='RGBA'
s.render.filepath=sys.argv[-1]
s.world=bpy.data.worlds.new("Skylight")
s.world.use_nodes=True
s.world.node_tree.nodes["Background"].inputs[0].default_value=(.42,.58,.8,1)
s.world.node_tree.nodes["Background"].inputs[1].default_value=.4
def material(name,colour,metal,rough,light,ior=1.46):
 m=bpy.data.materials.new(name)
 m.use_nodes=True
 bs=m.node_tree.nodes["Principled BSDF"]
 for k,v in [('Base Color',(*colour,1)),('Metallic',metal),('Roughness',rough),('Transmission Weight',light),('IOR',ior),('Coat Weight',.34)]:bs.inputs[k].default_value=v
 return m
def slab(pos,size,mat,rad):
 bpy.ops.mesh.primitive_cube_add(location=pos)
 ob=bpy.context.object
 ob.dimensions=size
 bpy.ops.object.transform_apply(location=False,rotation=False,scale=True)
 m=ob.modifiers.new('Hand polished rim','BEVEL');m.width=rad;m.segments=10;m.harden_normals=True
 ob.modifiers.new("Facets","WEIGHTED_NORMAL")
 ob.data.materials.append(mat)
ice=material('Optical glass',(.74,.9,.99),.06,.102,.92,1.49)
silver=material('Palladium',(.65,.8,.96),.91,.185,0)
haze=material('Frosted underside',(.39,.61,.94),.12,.28,.45)
slab((0,0,0),(12,2.7,.235),ice,.11)
slab((0,.05,-.136),(11.84,2.43,.05),haze,.02)
slab((0,-1.19,-.14),(11.76,.043,.045),silver,.018)
for x in [-5.79,5.79]:
 slab((x,0,-.16),(.1,2.26,.075),silver,.033)
def aim(ob,t):
 ob.rotation_euler=(Vector(t)-ob.location).to_track_quat('-Z','Y').to_euler()
for idx,(p,w,h,e,c) in enumerate([((-2,2,5),6,.34,1800,(1,.98,.96)),((2,5,1),9,.55,520,(.5,.84,1)),((7,-4,2),2,.4,600,(.36,.56,1)),((-7,-5,1),3,.3,680,(.83,.96,1)),((-4,-1,1),.3,.13,44,(1,.72,.34))]):
 bpy.ops.object.light_add(type='AREA',location=p)
 l=bpy.context.object;l.data.energy=e;l.data.color=c;l.data.shape='RECTANGLE';l.data.size=w;l.data.size_y=h
 aim(l,(0,0,0))
bpy.ops.object.camera_add(location=(0,-20,5.65))
s.camera=bpy.context.object;aim(s.camera,(0,0,0));s.camera.data.type="ORTHO";s.camera.data.ortho_scale=12.18
bpy.ops.render.render(write_still=True)
