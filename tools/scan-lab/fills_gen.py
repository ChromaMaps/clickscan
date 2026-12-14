"""Pages with grey fills, a dark bar and a picture, under uneven light. Writes img + masks."""
import cv2, numpy as np, random, json, os
from PIL import Image, ImageDraw, ImageFont
F='/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf'
def page(rnd):
    W,H=1275,1650
    im=Image.new('L',(W,H),245); d=ImageDraw.Draw(im)
    fill=Image.new('L',(W,H),0); fd=ImageDraw.Draw(fill)
    pic=Image.new('L',(W,H),0); pd=ImageDraw.Draw(pic)
    f=ImageFont.truetype(F,22); fb=ImageFont.truetype(F,40)
    y=80
    if rnd.random()<0.5:
        d.rectangle([60,y,W-60,y+70],fill=40); pd.rectangle([60,y,W-60,y+70],fill=255)
        d.text((90,y+12),"REPORT HEADER",font=fb,fill=245); y+=110
    else:
        d.text((90,y),"Document Title",font=fb,fill=20); y+=80
    boxes=[]
    for b in range(rnd.randint(2,4)):
        g=rnd.choice([200,210,220,228])
        x0=rnd.choice([60,60,300]); x1=rnd.choice([W-60,700,W-300]) if x0==60 else W-60
        hgt=rnd.randint(90,260)
        d.rectangle([x0,y,x1,y+hgt],fill=g); fd.rectangle([x0+6,y+6,x1-6,y+hgt-6],fill=255)
        for ty in range(y+15,y+hgt-25,30): d.text((x0+20,ty),"Shaded box text line with some words %d"%ty,font=f,fill=25)
        y+=hgt+40
        for t in range(rnd.randint(2,5)):
            d.text((80,y),"Plain paragraph text that runs across the page, lorem ipsum %d"%t,font=f,fill=25); y+=30
        y+=20
        if y>H-300: break
    if rnd.random()<0.6 and y<H-260:
        arr=np.array(im); ph=np.random.RandomState(rnd.randint(0,999)).rand(18,24)
        ph=cv2.resize((60+150*ph).astype(np.uint8),(360,200),interpolation=cv2.INTER_CUBIC)
        arr[y:y+200,W-460:W-100]=ph; im=Image.fromarray(arr); pd.rectangle([W-460,y,W-100,y+200],fill=255)
    return np.array(im).astype(np.float32),np.array(fill),np.array(pic)
def light(shape,rnd):
    H,W=shape; yy,xx=np.mgrid[0:H,0:W].astype(np.float32)
    a=rnd.uniform(0,6.28); g=0.75+0.25*((np.cos(a)*xx/W+np.sin(a)*yy/H)+1)/2
    I=g
    if rnd.random()<0.6:  # lamp streak
        cx=rnd.uniform(0.2,0.8)*W; I=I*(1+0.12*np.exp(-((xx-cx)/(0.08*W))**2))
    if rnd.random()<0.7:  # hard-ish hand shadow
        mask=np.zeros(shape,np.float32)
        cx,cy=rnd.uniform(0,W),rnd.choice([0,H]); r=rnd.uniform(0.25,0.45)*W
        cv2.ellipse(mask,(int(cx),int(cy)),(int(r),int(r*0.7)),rnd.uniform(0,180),0,360,1,-1)
        mask=cv2.GaussianBlur(mask,(0,0),rnd.uniform(8,40))
        I=I*(1-rnd.uniform(0.3,0.5)*mask)
    return I/I.max()
rnd=random.Random(5); meta=[]
for i in range(24):
    P,fm,pm=page(rnd); I=light(P.shape,rnd)
    tint=np.array([rnd.uniform(0.8,0.92),rnd.uniform(0.9,0.97),1.0])  # BGR warm
    img=(P[...,None]*I[...,None]*tint*rnd.uniform(0.75,1.0))
    img=cv2.GaussianBlur(img,(0,0),0.8)+np.random.RandomState(i).randn(*img.shape)*3
    cv2.imwrite('fills/%02d.png'%i,np.clip(img,0,255).astype(np.uint8))
    cv2.imwrite('fills/%02d_gt.png'%i,P.astype(np.uint8)); cv2.imwrite('fills/%02d_fill.png'%i,fm); cv2.imwrite('fills/%02d_pic.png'%i,pm)
print('ok')
