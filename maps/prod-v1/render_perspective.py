"""Draw an oblique preview of the actual generated blocks, without launching a client."""

import math
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"local/map-tools/deps"))
import numpy as np
from PIL import Image, ImageDraw, ImageFont
from build_map import rgb, X0, Z0, Y0

HERE=Path(__file__).resolve().parent


def main():
    saved=np.load(HERE/"layout.npz")
    states=list(saved["states"])
    full=saved["blocks"]
    low,high=30,106
    b=full[low-Y0:high-Y0].copy()
    for i,state in enumerate(states):
        if state.split("[")[0] in ["barrier","tinted_glass"]:
            b[b==i]=0
    occupied=b!=0
    up=occupied.copy(); up[:-1]&=~occupied[1:]
    left=occupied.copy(); left[:,:,1:]&=~occupied[:,:,:-1]
    front=occupied.copy(); front[:,1:,:]&=~occupied[:,:-1,:]
    # Hide the artificial cutaway at the outer edge and at the lower clipping plane.
    left[:,:,0]=False; front[:,0,:]=False
    faces=[]
    for direction,mask in [(0,up),(1,left),(2,front)]:
        for y,z,x in np.argwhere(mask):
            wx,wy,wz=int(x)+X0,int(y)+low,int(z)+Z0
            if direction and wy==low:
                continue
            faces.append((wx+wz-1.5*wy,direction,wx,wy,wz,int(b[y,z,x])))
    faces.sort(reverse=True)
    scale=3.6
    def projected(x,y,z):
        return (x-z)*scale,-(x+z)*scale*.5-y*scale*1.2
    corners=[projected(x,y,z) for x in [X0,X0+b.shape[2]] for z in [Z0,Z0+b.shape[1]] for y in [30,110]]
    minx=min(p[0] for p in corners); maxx=max(p[0] for p in corners)
    miny=min(p[1] for p in corners); maxy=max(p[1] for p in corners)
    width=math.ceil(maxx-minx)+120; height=math.ceil(maxy-miny)+180
    image=Image.new("RGB",(width,height),"#13232b")
    draw=ImageDraw.Draw(image)
    def point(x,y,z):
        a,c=projected(x,y,z); return a-minx+60,c-miny+110
    colors=[rgb(s) for s in states]
    for depth,direction,x,y,z,material in faces:
        if direction==0:
            vertices=[(x,y+1,z),(x+1,y+1,z),(x+1,y+1,z+1),(x,y+1,z+1)]
            shade=1.0
        elif direction==1:
            vertices=[(x,y,z),(x,y,z+1),(x,y+1,z+1),(x,y+1,z)]
            shade=.64
        else:
            vertices=[(x,y,z),(x+1,y,z),(x+1,y+1,z),(x,y+1,z)]
            shade=.80
        variation=1+(((x*17+y*23+z*31)%13)-6)*.008
        color=tuple(min(255,int(c*shade*variation)) for c in colors[material])
        draw.polygon([point(*p) for p in vertices],fill=color)
    title=ImageFont.truetype("C:/Windows/Fonts/seguisb.ttf",34)
    text=ImageFont.truetype("C:/Windows/Fonts/segoeui.ttf",18)
    draw.text((55,23),"MOYU QUARRY  /  PROD v1",font=title,fill="#eee1c4")
    draw.text((55,70),"Harbor town  /  Three mine tiers  /  Two escape adits",font=text,fill="#a3b9bc")
    draw.text((55,height-42),"Oblique projection of saved blocks; simplified block shapes, not a game screenshot",font=text,fill="#94aaad")
    image.save(HERE/"perspective.png")
    print("Rendered",len(faces),"visible block faces")


if __name__=="__main__":
    main()
