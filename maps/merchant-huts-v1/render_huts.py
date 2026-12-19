"""Render shape-aware, textured schematic previews directly from vanilla block models."""

from functools import lru_cache
import io
import json
import math
from pathlib import Path
import sys
import zipfile

HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[1]
sys.path.insert(0,str(ROOT/"local/map-tools/deps"))
import numpy as np
from PIL import Image,ImageDraw,ImageFont,ImageEnhance

JAR=zipfile.ZipFile(ROOT/"local/minecraft-client/versions/1.21.11/1.21.11.jar")
SCALE=19


def parse(state):
    name,_,props=state.partition("[")
    return name,dict(item.split("=",1) for item in props.rstrip("]").split(",") if item)


def matches(condition,props):
    if "OR" in condition:return any(matches(c,props) for c in condition["OR"])
    if "AND" in condition:return all(matches(c,props) for c in condition["AND"])
    return all(props.get(k,"false") in str(v).split("|") for k,v in condition.items())


@lru_cache(None)
def model(path):
    path=path.removeprefix("minecraft:")
    if path.startswith("builtin/"):return {"elements":[],"textures":{}}
    raw=json.loads(JAR.read("assets/minecraft/models/"+path+".json"))
    inherited=model(raw["parent"]) if "parent" in raw else {"elements":[],"textures":{}}
    return {"elements":raw.get("elements",inherited["elements"]),
            "textures":dict(inherited["textures"],**raw.get("textures",{}))}


@lru_cache(None)
def block_models(state):
    name,props=parse(state)
    if name=="air":return []
    raw=json.loads(JAR.read("assets/minecraft/blockstates/"+name+".json"))
    values=[]
    for key,value in raw.get("variants",{}).items():
        cond=dict(item.split("=",1) for item in key.split(",") if item)
        if all(props.get(k,v)==v for k,v in cond.items()):
            values.append(value[0] if isinstance(value,list) else value)
            break
    for part in raw.get("multipart",[]):
        if "when" not in part or matches(part["when"],props):
            value=part["apply"]; values.append(value[0] if isinstance(value,list) else value)
    return [(model(v["model"]),v.get("x",0),v.get("y",0)) for v in values]


@lru_cache(None)
def texture(path):
    path=path.removeprefix("minecraft:")
    image=Image.open(io.BytesIO(JAR.read("assets/minecraft/textures/"+path+".png"))).convert("RGBA")
    if image.height>image.width:image=image.crop((0,0,image.width,image.width))
    return image


def rotate(points,angle,axis,origin=(8,8,8)):
    r=math.radians(angle); a,c=math.sin(r),math.cos(r)
    rot={"x":np.array([[1,0,0],[0,c,-a],[0,a,c]]),
         "y":np.array([[c,0,a],[0,1,0],[-a,0,c]]),
         "z":np.array([[c,-a,0],[a,c,0],[0,0,1]])}[axis]
    return (points-np.array(origin))@rot.T+np.array(origin)


def face_vertices(lo,hi,side):
    x,y,z=lo; X,Y,Z=hi
    return np.array({
        "up":[[x,Y,z],[X,Y,z],[X,Y,Z],[x,Y,Z]],
        "down":[[x,y,Z],[X,y,Z],[X,y,z],[x,y,z]],
        "north":[[X,Y,z],[x,Y,z],[x,y,z],[X,y,z]],
        "south":[[x,Y,Z],[X,Y,Z],[X,y,Z],[x,y,Z]],
        "west":[[x,Y,z],[x,Y,Z],[x,y,Z],[x,y,z]],
        "east":[[X,Y,Z],[X,Y,z],[X,y,z],[X,y,Z]]}[side],dtype=float)


def project(points):
    p=np.asarray(points)
    return np.stack(((p[...,0]+p[...,2])*SCALE,(-p[...,0]+p[...,2])*.5*SCALE-p[...,1]*1.18*SCALE),axis=-1)


def face_image(face,lo,hi,side,textures):
    key=face["texture"]
    while key.startswith("#"):key=textures[key[1:]]
    image=texture(key)
    if "uv" in face:
        u,v,U,V=face["uv"]
    else:
        x,y,z=lo; X,Y,Z=hi
        u,v,U,V={"up":(x,z,X,Z),"down":(x,z,X,Z),
                 "north":(16-X,16-Y,16-x,16-y),"south":(x,16-Y,X,16-y),
                 "west":(z,16-Y,Z,16-y),"east":(16-Z,16-Y,16-z,16-y)}[side]
    flipx,flipy=U<u,V<v
    width=image.width
    crop=image.crop((round(min(u,U)*width/16),round(min(v,V)*width/16),round(max(u,U)*width/16),round(max(v,V)*width/16)))
    if crop.width==0 or crop.height==0:return None
    if flipx:crop=crop.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
    if flipy:crop=crop.transpose(Image.Transpose.FLIP_TOP_BOTTOM)
    if face.get("rotation"):crop=crop.rotate(-face["rotation"],expand=True)
    return crop


def textured_quad(canvas,quad,img,brightness):
    if img is None:return
    low=np.floor(quad.min(axis=0)).astype(int); high=np.ceil(quad.max(axis=0)).astype(int)
    w,h=high-low
    if w<=0 or h<=0:return
    p0,p1,_,p3=quad-low
    matrix=np.column_stack((p1-p0,p3-p0))
    if abs(np.linalg.det(matrix))<.01:return
    inv=np.linalg.inv(matrix)
    uv=np.diag([img.width,img.height])@inv
    offset=-uv@p0
    transformed=img.transform((w,h),Image.Transform.AFFINE,(uv[0,0],uv[0,1],offset[0],uv[1,0],uv[1,1],offset[1]),resample=Image.Resampling.NEAREST)
    rgb=ImageEnhance.Brightness(transformed.convert("RGB")).enhance(brightness)
    rgb.putalpha(transformed.getchannel("A"))
    canvas.alpha_composite(rgb,(int(low[0]),int(low[1])))


def render(record,cutaway=False):
    saved=np.load(HERE/(record["file"].split("-")[1]+"-layout.npz"))
    blocks=saved["blocks"].copy(); states=saved["states"].tolist()
    if cutaway:blocks[record["roof_start_local_y"]:]=0
    # South and west faces face the camera; triangles use world-space depth sorting.
    camera=np.array([-1.,1.7,1.])
    faces=[]
    for y,z,x in np.argwhere(blocks!=0):
        state=states[int(blocks[y,z,x])]
        for obj,rx,ry in block_models(state):
            for element in obj["elements"]:
                lo,hi=element["from"],element["to"]
                for side,face in element["faces"].items():
                    vertices=face_vertices(lo,hi,side)
                    normal={"up":[0,1,0],"down":[0,-1,0],"north":[0,0,-1],"south":[0,0,1],"west":[-1,0,0],"east":[1,0,0]}[side]
                    normal=np.array([normal],dtype=float)
                    if "rotation" in element:
                        rot=element["rotation"]
                        vertices=rotate(vertices,rot["angle"],rot["axis"],rot["origin"])
                        normal=rotate(normal,rot["angle"],rot["axis"],(0,0,0))
                    if rx:
                        vertices=rotate(vertices,-rx,"x");normal=rotate(normal,-rx,"x",(0,0,0))
                    if ry:
                        vertices=rotate(vertices,-ry,"y");normal=rotate(normal,-ry,"y",(0,0,0))
                    normal=normal[0]
                    if normal@camera<=0.01:continue
                    points=vertices/16+np.array([x,y,z])
                    depth=points.mean(axis=0)@camera
                    brightness=.7+.3*max(normal[1],0)+.10*max(normal[2],0)
                    if block_name(state) in ("lantern","sea_lantern","campfire"):brightness=1.05
                    img=face_image(face,lo,hi,side,obj["textures"])
                    faces.append((depth,points,img,brightness))
    all_points=np.concatenate([project(f[1]) for f in faces])
    minimum=all_points.min(axis=0); maximum=all_points.max(axis=0)
    size=np.ceil(maximum-minimum).astype(int)
    canvas=Image.new("RGBA",(int(size[0])+100,int(size[1])+170),"#17232b")
    for _,points,img,brightness in sorted(faces,key=lambda f:f[0]):
        q=project(points)-minimum+np.array([50,100])
        textured_quad(canvas,q,img,brightness)
    draw=ImageDraw.Draw(canvas)
    font=ImageFont.truetype("C:/Windows/Fonts/msyh.ttc",24)
    small=ImageFont.truetype("C:/Windows/Fonts/consola.ttf",15)
    draw.text((25,18),record["name"]+(" / 室内剖视" if cutaway else ""),font=font,fill="#f1e4c8")
    draw.text((25,58),f"Origin {' / '.join(str(n) for n in record['origin'])}   Front SOUTH (+Z)",font=small,fill="#abc5ca")
    draw.text((25,canvas.height-35),"Offline block-model preview / not an in-game screenshot",font=small,fill="#abc5ca")
    name=record["file"].replace(".litematic","-interior.png" if cutaway else "-preview.png")
    canvas.convert("RGB").save(HERE/name)
    return name


def block_name(state):return state.split("[")[0]


def main():
    manifest=json.loads((HERE/"manifest.json").read_text(encoding="utf-8"))
    images=[]
    for record in manifest["buildings"]:
        for cutaway in (False,True):
            name=render(record,cutaway);images.append(name);print(name,flush=True)
    first=Image.open(HERE/images[0]);second=Image.open(HERE/images[2]); height=820
    previews=[]
    for source in (first,second):
        ratio=min(710/source.width,height/source.height)
        previews.append(source.resize((int(source.width*ratio),int(source.height*ratio)),Image.Resampling.LANCZOS))
    board=Image.new("RGB",(1460,height+40),"#17232b")
    for i,img in enumerate(previews):board.paste(img,(20+i*730+(710-img.width)//2,20+(height-img.height)//2))
    board.save(HERE/"two-huts-preview.png")
    plan=Image.open(HERE/"reference/town-sites.png");draw=ImageDraw.Draw(plan)
    font=ImageFont.truetype("C:/Windows/Fonts/consola.ttf",16)
    for i,record in enumerate(manifest["buildings"]):
        x,_,z=record["origin"];w,_,d=record["size_xyz"]
        left,top=60+(x+82)*7,60+(z+50)*7
        color="#6de0d4" if i==0 else "#f0ca77"
        draw.rectangle((left,top,left+w*7,top+d*7),outline=color,width=4)
        draw.text((left,top-20),"01 BUYBACK" if i==0 else "02 ADVENTURER",font=font,fill=color)
        draw.line((left+w*3.5,top+d*7,left+w*3.5,top+d*7+12),fill=color,width=3)
    plan.save(HERE/"placement-plan.png")


if __name__=="__main__":main()
