# 从抠图采样粒子花束：每点 float32×7：x 右, y 沿茎向上, z 向观者（米，握点为原点）, r g b, 类别(0 花 1 叶茎)
import cv2,numpy as np
d=cv2.imread('day.jpg').astype(np.float32);a=cv2.imread('mask2.png',0)>0
H,W=a.shape;yy,xx=np.indices((H,W));b,g,r=d[...,0],d[...,1],d[...,2]
f=a&(xx>880)&(yy<975)
skin=(r-b>45)&(r>150)&(r-g>14)&(yy>645);green=(g>=r-4)&(g>b+12)
f&=(yy<650)|((xx>1040)&(xx<1090)&green)
f&=~((yy>595)&(yy<632)&(d.max(2)<70)&((xx<1030)|(xx>1098)))
rng=np.random.default_rng(5);ys,xs=np.nonzero(f);print(len(ys))
N=5200;i=rng.choice(len(ys),N,replace=len(ys)<N);x=xs[i]+rng.random(N);y=ys[i]+rng.random(N)
gx,gy=1062.,770.;u=.00062
# 立体起伏：花朵碗形向前，茎聚拢，叶子向两侧后弯
z=np.zeros(N)
for cx,cy,R,dz in((975,503,72,.022),(1100,458,80,.030),(997,375,26,-.012)):
  q=np.hypot(x-cx,y-cy)/R;k=q<1.1;z[k]=dz+.020*(q[k]**2)-.006
z+=np.where((y>500)&(x<1010)&(y>565),-.02*np.abs(x-1062)/150,0)+np.where((x>1105)&(y>495),.02*np.abs(x-1062)/150,0)+rng.normal(0,.002,N)
c=d[ys[i],xs[i]][:,::-1]/255;L=c.max(1);c=np.clip(c*1.06+.02,0,1);c=np.where((L<.3)[:,None],c*.6+np.array([.16,.24,.12]),c)
kind=((c[:,1]>c[:,0])*1.)
o=np.stack([(x-gx)*u,-(y-gy)*u,z,c[:,0],c[:,1],c[:,2],kind],1).astype('<f4');o.tofile('bouquet.dat');print(o[:,:3].min(0),o[:,:3].max(0))
im=np.full((900,700,3),60,np.uint8)
for p in o: cv2.circle(im,(int(350+p[0]*1500),int(600-p[1]*1500)),2,tuple(int(v*255) for v in p[5:2:-1]),-1)
t=cv2.imread('m2.jpg');im=cv2.resize(im,(318,408));cv2.imwrite('chk2.jpg',np.hstack([t,im]))
