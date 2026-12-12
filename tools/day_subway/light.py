# 把画死在座椅 / 墙上的阳光拆出来：day_pano.webp 变成无光斑版，光斑单独成一张可左右循环的 day_light.png
import cv2,numpy as np
im=cv2.imread('day_pano.webp',-1);o=im[...,:3].astype(np.float32);PH,PW=o.shape[:2]
yy,xx=np.indices((PH,PW))
b,g,r=o[...,0],o[...,1],o[...,2]
zone=np.zeros((PH,PW),bool)
zone[1150:1600,905:3300]=True
zone[740:1200,2775:3330]=True
zone[1154:1200,1440:2800]=True
zone&=~((xx>2905)&(xx<3235)&(yy>595)&(yy<868))
zone&=~((np.abs(xx-1563)<26))
warm=(r-b); base=np.where(yy<1180,14,8)
m=np.clip((warm-base-10)/34,0,1)*zone; m=cv2.GaussianBlur(m.astype(np.float32),(0,0),1.5)
# 椅面上的黄绿光：绿-蓝
m2=np.clip(((g-b)-26)/26,0,1)*zone; m=np.maximum(m,m2)
lit=cv2.dilate((m>.06).astype(np.uint8),np.ones((9,9)))>0
line=(o.max(2)<112)
def fill(src,ok,sig):
  num=cv2.GaussianBlur(src*ok[...,None],(0,0),sig);den=cv2.GaussianBlur(ok.astype(np.float32),(0,0),sig);return num,den
ok=(zone&~lit&~line).astype(np.float32)
# 分带填充，避免椅背 / 椅面 / 座沿互相串色
out=o.copy()
for y0,y1 in((740,1154),(1154,1180),(1184,1486),(1486,1552),(1552,1600)):
  s=o[y0:y1];k=ok[y0:y1];res=None
  for sig in(12,40,120,400):
    nu,de=fill(s,k,sig);v=nu/np.maximum(de,1e-4)[...,None]
    if res is None: res=v;conf=np.clip(de*6,0,1)[...,None]
    else: res=res*conf+v*(1-conf);conf=np.maximum(conf,np.clip(de*6,0,1)[...,None])
  L=(lit[y0:y1]&zone[y0:y1]).astype(np.float32);L=cv2.GaussianBlur(L,(0,0),2)
  # 保留缝线：比周围暗的细节
  loc=cv2.medianBlur(s.max(2).clip(0,255).astype(np.uint8),21).astype(np.float32);d=np.clip((loc-s.max(2)-18)/50,0,1)[...,None]
  tgt=res*(1-d*.72)
  out[y0:y1]=s*(1-L[...,None])+tgt*L[...,None]
cv2.imwrite('day_pano2.webp',np.dstack([out,im[...,3]]).clip(0,255).astype(np.uint8),[cv2.IMWRITE_WEBP_QUALITY,92])
cv2.imwrite('m.jpg',np.vstack([cv2.resize(out[700:1660,850:3400],None,fx=.6,fy=.6).clip(0,255),cv2.cvtColor(cv2.resize(m[700:1660,850:3400]*255,None,fx=.6,fy=.6),cv2.COLOR_GRAY2BGR)]))
np.save('lightm.npy',m)

# ---- 光斑循环贴图：2048 宽，对应全景 y 740..1556
T=np.zeros((816,2048),np.float32)
mm=m.copy();mm[1152:1184]=np.maximum(mm[1152:1184],0)
def stamp(x0,x1,y0,y1,X,k=1.,sc=1.,fade=50):
  p=mm[y0:y1,x0:x1].copy();h_,w_=p.shape
  e=np.clip(np.minimum(np.arange(w_),w_-1-np.arange(w_))/fade,0,1);p*=e[None]
  q=cv2.resize(p,None,fx=sc,fy=1);ix=(np.arange(q.shape[1])+X)%2048
  T[y0-740:y1-740,ix]=np.maximum(T[y0-740:y1-740,ix],q*k)
# 斜射的阳光：几束平行光带，边缘和内部被树叶影子打碎（左右循环）
rng=np.random.default_rng(12)
def noise(cell,seed):
  q=np.random.default_rng(seed).random((816//cell+3,2048//cell)).astype(np.float32);q=np.hstack([q,q,q])
  n_=cv2.resize(q,None,fx=cell,fy=cell,interpolation=cv2.INTER_CUBIC);w0=q.shape[1]//3*cell;return n_[:816,w0:w0+2048]
Yg,Xg=np.indices((816,2048)).astype(np.float32)
n1=noise(64,1)-.5;n2=noise(32,2)-.5;n3=noise(16,3)-.5
sx=(Xg+Yg*.82+n1*70+n2*55+n3*34)%2048
band=np.zeros((816,2048),np.float32)
for c_,w_,k_ in((150,120,1.),(420,46,.8),(760,150,1.),(1010,36,.7),(1290,100,.95),(1530,60,.85),(1800,130,1.)):
  dd_=np.abs((sx-c_+1024)%2048-1024);band=np.maximum(band,np.clip((w_-dd_)/10,0,1)*k_)
leaf=np.clip((n1*.5+n2*1.0+n3*.5+.25)/.05,0,1)
T[:746]=(band*(.12+.88*leaf))[:746]*np.clip((Yg[:746]-10)/160,0,1)*np.clip((735-Yg[:746])/200,0,1)
mm2=mm[1486:1552,2110:3290];L=1180
s1=np.zeros((66,2048),np.float32)
for X,a0,a1 in((0,0,1180),(1110,0,1010)):
  p=mm2[:,a0:a1].copy();n_=a1-a0;e=np.clip(np.minimum(np.arange(n_),n_-1-np.arange(n_))/40,0,1);ix=(np.arange(n_)+X)%2048;s1[:,ix]=np.maximum(s1[:,ix],p*e)
T[746:812]=s1
# 竖直小缝（线稿处的断口）补平
T=cv2.morphologyEx(T,cv2.MORPH_CLOSE,np.ones((9,5)));T=cv2.GaussianBlur(np.hstack([T[:,-40:],T,T[:,:40]]),(0,0),2.2)[:,40:-40]
tex=np.zeros((816,2048,4),np.uint8);tex[...,:3]=(112,204,250);tex[...,3]=(T*.50*255).clip(0,255)
cv2.imwrite('day_light.png',cv2.resize(tex,(1024,408),interpolation=cv2.INTER_AREA))
cv2.imwrite('m2.jpg',cv2.resize(T*255,None,fx=.5,fy=.5))
