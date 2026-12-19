"""Render the saved block array, hiding the Nether roof for an authoring overview."""

import math
import sys
from pathlib import Path

ROOT=Path(__file__).resolve().parents[2]
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(ROOT/"local/map-tools/deps"))
import numpy as np
from PIL import Image,ImageDraw,ImageFont

COLORS={"air":"17161c","netherrack":"713f43","blackstone":"39353e","basalt":"555761",
    "polished_basalt":"73747a","polished_blackstone":"4d4657","polished_blackstone_bricks":"494353",
    "cracked_polished_blackstone_bricks":"56454c","chiseled_polished_blackstone":"62586a",
    "polished_blackstone_wall":"6e6475","polished_blackstone_brick_stairs":"63596b",
    "gold_block":"e7ba52","smooth_quartz":"e6dfd1","obsidian":"30213e","nether_portal":"b06ae2",
    "crimson_nylium":"9a3f54","warped_nylium":"307f81","crimson_stem":"744956","warped_stem":"3c7378",
    "nether_wart_block":"923746","warped_wart_block":"2f8983","crimson_planks":"92526f","warped_planks":"398e8b",
    "shroomlight":"f0b15d","glowstone":"d9b36c","soul_soil":"685548","lava":"fa8243",
    "orange_stained_glass":"ed9b4d","red_stained_glass":"c54f67","cyan_stained_glass":"40b3bd",
    "iron_chain":"979399","lantern":"ffce7d","soul_lantern":"8ae0dd","pointed_dripstone":"886c60",
    "nether_quartz_ore":"cfaeac","nether_gold_ore":"bc9750","ancient_debris":"96786c","bedrock":"3c3c44"}


def rgb(state):
    value=COLORS.get(state.split("[")[0],"786474")
    return tuple(int(value[i:i+2],16) for i in [0,2,4])


def font(size,bold=False):
    return ImageFont.truetype("C:/Windows/Fonts/seguisb.ttf" if bold else "C:/Windows/Fonts/segoeui.ttf",size)


def oblique(b,states,origin,scale,path,title,subtitle):
    x0,y0,z0=origin
    b=b.copy()
    for i,s in enumerate(states):
        if s.split("[")[0] in ["barrier"]: b[b==i]=0
    occupied=b!=0
    up=occupied.copy(); up[:-1]&=~occupied[1:]
    left=occupied.copy(); left[:,:,1:]&=~occupied[:,:,:-1]
    front=occupied.copy(); front[:,:-1,:]&=~occupied[:,1:,:]
    left[:,:,0]=False; front[:,-1,:]=False
    faces=[]
    for direction,mask in [(0,up),(1,left),(2,front)]:
        for y,z,x in np.argwhere(mask):
            wx,wy,wz=int(x)+x0,int(y)+y0,int(z)+z0
            if direction and wy==y0: continue
            faces.append((wx-wz-1.6*wy,direction,wx,wy,wz,int(b[y,z,x])))
    faces.sort(reverse=True)
    def project(x,y,z): return ((x+z)*scale,(-x+z)*scale*.5-y*scale*1.2)
    corners=[project(x,y,z) for x in [x0,x0+b.shape[2]] for y in [y0,y0+b.shape[0]] for z in [z0,z0+b.shape[1]]]
    minx=min(p[0] for p in corners); maxx=max(p[0] for p in corners)
    miny=min(p[1] for p in corners); maxy=max(p[1] for p in corners)
    width=math.ceil(maxx-minx)+100; height=math.ceil(maxy-miny)+160
    image=Image.new("RGB",(width,height),"#17161f"); draw=ImageDraw.Draw(image)
    def point(x,y,z):
        a,c=project(x,y,z); return (a-minx+50,c-miny+100)
    colors=[rgb(s) for s in states]
    for _,direction,x,y,z,material in faces:
        if direction==0:
            vertices=[(x,y+1,z),(x+1,y+1,z),(x+1,y+1,z+1),(x,y+1,z+1)]; shade=1.1
        elif direction==1:
            vertices=[(x,y,z),(x,y,z+1),(x,y+1,z+1),(x,y+1,z)]; shade=.7
        else:
            vertices=[(x,y,z+1),(x+1,y,z+1),(x+1,y+1,z+1),(x,y+1,z+1)]; shade=.88
        if states[material].split("[")[0] in ["lava","shroomlight","nether_portal","lantern","soul_lantern"]: shade=1.1
        variation=1+(((x*17+y*23+z*31)%13)-6)*.009
        color=tuple(min(255,int(c*shade*variation)) for c in colors[material])
        draw.polygon([point(*p) for p in vertices],fill=color)
    draw.text((40,20),title,font=font(29,True),fill="#f0e1c6")
    draw.text((40,61),subtitle,font=font(16),fill="#a7a2b5")
    draw.text((40,height-35),"Saved-block preview / simplified shapes / not an in-game screenshot",font=font(15),fill="#a39aaa")
    image.save(path)


def main():
    layout=np.load(HERE/"layout.npz"); states=list(layout["states"]); blocks=layout["blocks"]
    oblique(blocks[28:100],states,(-96,28,-48),3.7,HERE/"perspective.png",
        "MOYU / NETHER FOUNDRY","Three mine tiers / Three bridges / Twin return galleries / Roof hidden")
    oblique(layout["gate"],states,(-18,62,-10),11,HERE/"gate-preview.png",
        "THE GRAND GATE","37 W x 34 H x 23 D / Blackstone, quartz and gold / Front: south (+Z)")
    b=blocks[:100].copy()
    for i,s in enumerate(states):
        if s=="barrier": b[b==i]=0
    tops=b.shape[0]-1-np.argmax(b[::-1]!=0,axis=0)
    zz,xx=np.indices(tops.shape)
    palette=np.array([rgb(s) for s in states],dtype=np.uint8)
    colors=palette[b[tops,zz,xx]].astype(float)
    colors*=np.clip(.8+(tops-32)/120,.7,1.1)[:,:,None]
    overview=Image.fromarray(np.clip(colors,0,255).astype(np.uint8)).resize((768,832),Image.Resampling.NEAREST)
    canvas=Image.new("RGB",(1110,1000),"#17161f"); canvas.paste(overview,(32,113))
    draw=ImageDraw.Draw(canvas)
    draw.text((32,23),"MOYU / NETHER FOUNDRY",font=font(32,True),fill="#f0e1c6")
    draw.text((32,72),"192 x 208 blocks / North is up / Nether roof hidden",font=font(19),fill="#a7a2b5")
    markers=[("01",0,-5,"GRAND GATE"),("02",-39,52,"UPPER MINE / Y56"),("03",38,70,"MID GALLERY / Y44"),
        ("04",-17,78,"DEEP PIT / Y32"),("05",-76,103,"WEST RETURN"),("06",76,103,"EAST RETURN"),("07",0,112,"HIGH CROSSING")]
    for i,(number,x,z,name) in enumerate(markers):
        px=32+(x+96)*4; pz=113+(z+48)*4
        draw.ellipse((px-14,pz-14,px+14,pz+14),fill="#201c29",outline="#e7bd72",width=2)
        draw.text((px,pz),number,font=font(16,True),fill="#f5e9d2",anchor="mm")
        draw.text((828,131+i*78),number,font=font(20,True),fill="#dcb273")
        draw.text((828,161+i*78),name,font=font(17),fill="#d1cad5")
    draw.text((828,733),"104 quartz ore",font=font(18),fill="#c6bccd")
    draw.text((828,767),"72 Nether gold ore",font=font(18),fill="#c6bccd")
    draw.text((828,801),"6 ancient debris",font=font(18),fill="#c6bccd")
    draw.text((32,968),"Authoring preview generated from saved blocks; underground return galleries are below this top view",font=font(16),fill="#a39aaa")
    canvas.save(HERE/"overview.png")
    print("Rendered perspective.png, gate-preview.png and overview.png")


if __name__=="__main__": main()
