import cv2,numpy as np
d=cv2.imread('day.jpg');a=cv2.imread('mask.png',0)>0;H,W=a.shape
yy,xx=np.indices((H,W));b,g,r=[d[...,i].astype(int) for i in range(3)]
dark=(d.max(2)<95)
# 窗框横线
for y0,y1 in((597,605),(610,618),(624,633)):
  band=(yy>=y0)&(yy<=y1)
  keep=np.zeros((H,W),np.uint8)
  cv2.fillPoly(keep,[np.array([(905,560),(985,570),(1030,600),(1045,632),(1082,632),(1100,596),(1130,560),(1040,560)],np.int32)],1)
  cv2.fillPoly(keep,[np.array([(935,604),(960,604),(985,618),(1010,632),(1045,634),(1040,600),(985,590)],np.int32)],1)
  a&=~(band&(keep==0))
a&=~((yy>955)&dark&(((xx<600)&(xx>540))|((xx>1056)&(xx<1070))))
a&=~((yy>964)&(xx>1030)&(xx<1095))
st=(xx>1020)&(xx<1130)&(yy>500)&(yy<660)
a&=~(st&(b>=r-4)&(d.min(2)>95))                  # 茎之间露出的树
a&=~(st&(yy>590)&(yy<645)&(d.min(2)>120))
a&=~((yy>430)&(yy<465)&(xx>1140)&(b>=r)&(d.min(2)>80))
a&=~((yy<610)&(yy>575)&(xx<960)&(b>=r-6)&(d.min(2)>90))
a=a.astype(np.uint8)
n,l,s,_=cv2.connectedComponentsWithStats(a,connectivity=4)
for i in range(1,n):
  if s[i,4]<300:a[l==i]=0
cv2.imwrite('mask2.png',a*255)
# 羽化 alpha，颜色向外扩
al=cv2.GaussianBlur((a*255).astype(np.float32),(0,0),1.0); al=np.clip((al-70)*255/150,0,255)
core=cv2.erode(a,np.ones((2,2),np.uint8))
col=d.copy().astype(np.float32);w=core.astype(np.float32)
c=col*w[...,None]
for _ in range(6):
  bl=cv2.blur(c,(5,5));bw=cv2.blur(w,(5,5)); f=(w==0)&(bw>0); c[f]=bl[f]/bw[f][:,None]; w[f]=1
out=np.dstack([c,al])
# 底部渐隐
fade=np.clip((994-yy)/55.,0,1);out[...,3]*=fade*fade*(3-2*fade)
out=out.clip(0,255).astype(np.uint8)
L=out[600:996,370:720];R=out[310:996,870:1370]
L=cv2.resize(L,None,fx=1.6,fy=1.6,interpolation=cv2.INTER_CUBIC);R=cv2.resize(R,None,fx=1.6,fy=1.6,interpolation=cv2.INTER_CUBIC)
cv2.imwrite('hand_day_l.png',L);cv2.imwrite('hand_day_r.png',R);print(L.shape,R.shape)
def comp(i,bgc=(160,190,150)):
  A=i[...,3:]/255.;return (i[...,:3]*A+np.array(bgc)*(1-A)).astype(np.uint8)
x=comp(R);y=comp(L);p=np.full((x.shape[0],x.shape[1]+y.shape[1],3),150,np.uint8);p[:,y.shape[1]:]=x;p[-y.shape[0]:,:y.shape[1]]=y
cv2.imwrite('cut2.png',p)
# 干净的车厢：用相邻座椅补，软边
m0=cv2.dilate(a,cv2.getStructuringElement(2,(31,31))).astype(np.float32)
soft=cv2.GaussianBlur(m0,(0,0),5);hard=cv2.dilate(a,cv2.getStructuringElement(2,(11,11))).astype(np.float32)
soft=np.maximum(soft,cv2.GaussianBlur(hard,(0,0),1.2))*(yy>606)
src=np.zeros((H,W,3),np.float32);sw=np.zeros((H,W),np.float32)
def put(x0,x1,y0,y1,sh,f=14):
  w=np.clip(np.minimum((xx-x0)/f,(x1-xx)/f),0,1)*((yy>=y0)&(yy<y1))
  s=d[:,np.clip(np.arange(W)+sh,0,W-1)].astype(np.float32)
  src[:]+=s*w[...,None];sw[:]+=w
put(340,487,600,996,468);put(473,637,600,996,233);put(623,730,600,996,85)
put(880,1150,600,996,-173);put(1134,1400,600,996,205)
src/=np.maximum(sw,1e-3)[...,None]
soft*=sw>0.01
o=d*(1-soft[...,None])+src*soft[...,None]
# 花束压住的窗框下沿
fr=cv2.GaussianBlur(cv2.dilate(a,np.ones((9,9),np.uint8)).astype(np.float32),(0,0),2)*((yy>592)&(yy<634)&(xx>880)&(xx<1125))
o=o*(1-fr[...,None])+d[:,np.clip(np.arange(W)-200,0,W-1)]*fr[...,None]
cv2.imwrite('clean.png',o.clip(0,255).astype(np.uint8))
