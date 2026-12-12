import cv2,numpy as np
A="/Users/zhansitong/Claude Code/secret-garden-app-ch2/app/src/main/assets/subway/"
n=cv2.imread('pano_full.jpg').astype(np.float32);PH,PW=n.shape[:2]
c=cv2.imread('clean.png');H,W=c.shape[:2]
yy,xx=np.indices((PH,PW)).astype(np.float32)
def pmask(ps,bl=3):
  m=np.zeros((PH,PW),np.float32)
  for p in ps: cv2.fillPoly(m,[np.array(p,np.int32)],1.)
  return cv2.GaussianBlur(m,(0,0),bl) if bl else m
def mix(a,b,m): return a*(1-m[...,None])+b*m[...,None]
S=np.array([[1.228,0,1156],[0,1.2525,412]],np.float32)
def edge(i):
  g=cv2.cvtColor(i.astype(np.uint8),cv2.COLOR_BGR2GRAY);return cv2.GaussianBlur((255-g).astype(np.float32).clip(165,255)-165,(0,0),3)
msk=np.zeros((PH,PW),np.uint8);msk[430:600,1170:3080]=255;msk[600:860,2900:3080]=255;msk[600:850,1170:1290]=255;msk[440:600,1700:1760]=0
cc,M=cv2.findTransformECC(edge(c),edge(n),S.copy(),cv2.MOTION_AFFINE,(3,300,1e-6),msk,5)
print('ecc',cc,M);S=M if abs(M[0,0]-1.228)<.05 else S
np.save('S.npy',S)
w=cv2.warpAffine(c,S,(PW,PH),flags=cv2.INTER_CUBIC,borderMode=cv2.BORDER_REPLICATE).astype(np.float32)
x0=S[0,2];x1=S[0,2]+W*S[0,0];y0=S[1,2];y1=y0+H*S[1,1];print(x0,x1,y0,y1)
mir=n[:,np.clip(4205-np.arange(PW),0,PW-1)]
b=mix(n,mir,pmask([[(728,1700),(728,1055),(860,1055),(905,1180),(1300,1180),(1300,1700)]],3))
def day(i):
  L=(i*np.array([.114,.587,.299])).sum(2,keepdims=True)/255
  chroma=i-L*255
  l2=np.clip(1-(1-np.clip(L*1.12,0,1))**1.45,0,1)
  l2=np.where(L<.22,L*(l2/np.maximum(L,1e-3))*np.clip(.35+L*2.95,0,1),l2)
  return l2*255+chroma*.8
dd=day(b)
ref=w[900:1100,1185:1235].mean((0,1));have=dd[620:740,900:960].mean((0,1));print('wall',ref,have)
dd*=1+(ref/have-1)*np.clip(1-np.abs(xx-2100)/2600,.35,1)[...,None]
# 左侧乘客头部挡住的墙与海报
col=w[:,1172:1232].mean(1,keepdims=True)
col=col.copy();col[:880]=col[880:900].mean(0);wall=np.repeat(col,PW,1)
left=dd[700:760,905:950].mean((0,1));t=np.clip((1165-xx)/260,0,1)[...,None]
wall=wall*(1-t)+(wall*(left/ref))*t
wm=pmask([[(878,780),(1180,780),(1180,1206),(905,1206),(850,1120),(850,1040)]],12)*np.clip((1206-yy)/6,0,1)
dd=mix(dd,wall,wm)
ps=np.repeat(w[:,1168:1174].mean(1,keepdims=True),PW,1)
dd=mix(dd,ps,pmask([[(1004,768),(1185,768),(1185,858),(974,858),(974,836),(1004,836)]],1))
top=np.repeat(dd[745:746],PH,0)
dd=mix(dd,top,pmask([[(965,745),(1004,745),(1004,838),(965,838)]],1))
# 两侧座椅：把白天座椅按一个座位宽度平移接过去
wl=w[:,np.clip(np.arange(PW)+287,0,PW-1)];wr=w[:,np.clip(np.arange(PW)-272,0,PW-1)]
shade=lambda a,k:a*(1-.22*np.clip(k,0,1))[...,None]
R=[(3040,1176),(3268,1178),(3296,1330),(3290,1480),(3300,1700),(3040,1700)]
Lf=[(4205-x,y) for x,y in R]; Lf=[(min(x,1180) if x>1100 else x,y) for x,y in Lf]
dd=mix(dd,shade(wl,(1156-xx)/260),pmask([Lf+[]],2));dd=mix(dd,shade(wr,(xx-3094)/200),pmask([R],2))
# 下方两侧模糊条：压成平滑地面色
fl=pmask([[(728,1545),(905,1560),(905,1700),(728,1700)],[(3300,1560),(3475,1540),(3475,1700),(3300,1700)]],22)
dd=mix(dd,np.full_like(dd,1)*np.array([104,122,113])*(1-(yy[...,None]-1600).clip(0)/700),fl)
f=np.minimum((xx-x0)/60,(x1-xx)/np.where(yy<1165,170,40)).clip(0,1)*np.clip((yy-y0-2)/14,0,1);f=f*f*(3-2*f)
o=mix(dd,w,f)
fb=np.clip((yy-1608)/30,0,1)*np.clip((xx-900)/60,0,1)*np.clip((3300-xx)/60,0,1)*(np.abs(xx-1563)>34)
o=mix(o,np.full_like(o,1)*np.array([104,122,113])*(1-(yy[...,None]-1600)/700),fb)
# ---- 窗户
def sp(p): return [(p[i][0]*S[0,0]+p[i][1]*S[0,1]+S[0,2],p[i][0]*S[1,0]+p[i][1]*S[1,1]+S[1,2]) for i in range(len(p))]
win=np.zeros((H*2,W*2),np.uint8)
X0,Y0,X1,Y1,r=231,101,1306,599,42
for q in[((X0+r,Y0),(X1-r,Y1)),((X0,Y0+r),(X1,Y1-r))]: cv2.rectangle(win,tuple(2*v for v in q[0]),tuple(2*v for v in q[1]),255,-1)
for q in[(X0+r,Y0+r),(X1-r,Y0+r),(X0+r,Y1-r),(X1-r,Y1-r)]: cv2.circle(win,(2*q[0],2*q[1]),2*r,255,-1)
for p in[[(324,90),(358,90),(356,610),(327,610)],[(546,90),(581,90),(581,139),(575,139),(546,108)],[(807,90),(824,90),(822,131),(808,131)],[(998,90),(1049,90),(1048,117),(1026,132),(1001,132)],[(1212,90),(1276,90),(1276,112),(1246,132),(1214,132)]]:
  cv2.fillPoly(win,[np.array(p,np.int32)*2],0)
win=cv2.warpAffine(cv2.resize(win,(W,H),interpolation=cv2.INTER_AREA),S,(PW,PH),flags=cv2.INTER_LINEAR).astype(np.float32)/255
panes=[[(546,602),(562,592),(670,622),(670,1138),(538,1178),(540,1120),(538,780)],[(731,645),(757,650),(768,710),(770,1075),(752,1108),(731,1114)],
 [(318,455),(345,460),(368,495),(385,565),(385,1180),(368,1262),(318,1318)],
 [(3532,640),(3600,620),(3636,640),(3648,700),(3648,1160),(3530,1122)],[(3905,650),(3920,580),(3962,536),(4096,508),(4096,1262),(3960,1226),(3905,1180)]]
door=np.zeros((PH,PW),np.uint8)
for p in panes: cv2.fillPoly(door,[np.array(p,np.int32)],255,cv2.LINE_AA)
line=np.zeros((PH,PW),np.uint8)
for p in panes: cv2.polylines(line,[np.array([(x if x<4090 else 4200,y) for x,y in p],np.int32)],True,255,9,cv2.LINE_AA)
o=mix(o,np.zeros_like(o)+np.array([38,48,42]),line.astype(np.float32)/255)
hole=np.maximum(win,np.clip(door.astype(np.float32)/255-line.astype(np.float32)/255,0,1))
np.save('hole.npy',hole)
cv2.imwrite('p3.png',o.clip(0,255).astype(np.uint8))

# ==== 窗外：天空带 + 树带（可左右循环），分两层转动有远近差
day_=cv2.imread('day.jpg').astype(np.float32)
win_=day_[101:600,231:1307]            # 1076x499
def piece(x0,x1,flip=False,sc=1.):
  p=day_[136:598,x0:x1]
  if flip:p=p[:,::-1]
  if sc!=1: p=cv2.resize(p,None,fx=sc,fy=sc,interpolation=cv2.INTER_CUBIC)[-462:]
  return p
def loop(ps,ov=90):
  W_=sum(p.shape[1]-ov for p in ps);o_=np.zeros((462,W_,3),np.float32);ws=np.zeros((462,W_,1),np.float32);x=0
  for p in ps:
    k=p.shape[1];wt=np.minimum(np.minimum((np.arange(k)+1)/ov,(k-np.arange(k))/ov),1);wt=(wt*wt*(3-2*wt))[None,:,None]
    ix=(np.arange(k)+x)%W_;o_[:,ix]+=p*wt;ws[:,ix]+=wt;x+=k-ov
  return o_/np.maximum(ws,1e-3)
tr=loop([piece(362,893),piece(450,893,True,1.18),piece(1215,1300,False,1.25),piece(450,893,False,1.3),piece(450,893,True)])
print('tree strip',tr.shape)
b_,g_,r_=tr[...,0],tr[...,1],tr[...,2]
sky=np.clip((b_-np.maximum(g_*.93,r_)-8)/26,0,1)            # 蓝
white=np.clip((tr.min(2)-198)/24,0,1)*(np.indices(tr.shape[:2])[0]<250)
sm=np.maximum(sky,white);sm[300:]=0
sm=cv2.morphologyEx(sm,cv2.MORPH_OPEN,np.ones((3,3)))
al=1-cv2.GaussianBlur(sm,(0,0),1.6)
# 去掉孤立云块
bn=(al>.5).astype(np.uint8);nn,ll,ss,_=cv2.connectedComponentsWithStats(bn)
for i in range(1,nn):
  if ss[i,1]+ss[i,3]<440 or ss[i,4]<3000: al[cv2.dilate((ll==i).astype(np.uint8),np.ones((9,9)))>0]=0
al=np.clip((al-.35)/.5,0,1)
# 边缘颜色取自树冠内部，避免透出原图天空色
w_=(cv2.erode((al>.97).astype(np.uint8),np.ones((3,3)))).astype(np.float32);c_=tr*w_[...,None];n_=w_.copy()
for _ in range(7):
  bl=cv2.blur(c_,(5,5));bw=cv2.blur(n_,(5,5));f_=(n_==0)&(bw>1e-4);c_[f_]=bl[f_]/bw[f_][:,None];n_[f_]=1
tr=np.where(n_[...,None]>0,c_,tr);al*=n_
al*=np.clip(np.arange(462)/30.,0,1)[:,None]
# 半透明处去掉天空颜色
# 树下方继续延伸（低头时能看到草坡）
ext=tr[341:461][::-1]*np.linspace(1,.75,120)[:,None,None]
tc=np.vstack([tr,ext]);ta=np.vstack([al,np.ones((120,al.shape[1]),np.float32)])
tree=np.dstack([tc,ta*255]).clip(0,255).astype(np.uint8)
tree=cv2.resize(tree,(2048,600),interpolation=cv2.INTER_AREA)
cv2.imwrite('day_trees.png',tree)
# 天空：竖直渐变 + 云
g0=day_[145:165,640:820].mean((0,1));g1=day_[360:380,760:800].mean((0,1))
SH,SW=640,2048;t=np.linspace(0,1,SH)[:,None,None]
sk=np.repeat(g0*(1-np.clip(t*1.15,0,1))+g1*np.clip(t*1.15,0,1),SW,1).astype(np.float32);sk=np.clip(sk*1.02,0,255)
def cloud(x0,x1,y0,y1,X,Y,sc,flip=False):
  p=day_[y0:y1,x0:x1];a_=np.clip((p[...,2]-(p[...,0]*.0+168))/60,0,1)*np.clip((p.min(2)-165)/50,0,1)
  a_=cv2.GaussianBlur(a_,(0,0),1.2);e=np.minimum.reduce([np.indices(a_.shape)[1],x1-x0-1-np.indices(a_.shape)[1],np.indices(a_.shape)[0],y1-y0-1-np.indices(a_.shape)[0]])/8;a_*=np.clip(e,0,1)
  if flip:p=p[:,::-1];a_=a_[:,::-1]
  p=cv2.resize(p,None,fx=sc,fy=sc,interpolation=cv2.INTER_CUBIC);a_=cv2.resize(a_,None,fx=sc,fy=sc)[...,None]
  hh,ww=p.shape[:2];ix=(np.arange(ww)+X)%SW;sk[Y:Y+hh,ix]=sk[Y:Y+hh,ix]*(1-a_)+p*a_
cloud(622,858,232,345,120,330,1.25);cloud(850,1098,205,285,620,290,1.3)
cloud(622,858,232,345,1050,250,1.6,True);cloud(850,1098,205,285,1560,350,1.5,True);cloud(850,1098,205,285,380,180,.9,True);cloud(622,858,232,345,1400,170,.8)
cv2.imwrite('day_sky.jpg',sk.clip(0,255).astype(np.uint8),[1,93])
prev=sk.copy();tt=tree.astype(np.float32);
pr=prev[40:640];pr=pr*(1-tt[...,3:]/255)+tt[...,:3]*tt[...,3:]/255
cv2.imwrite('strip.jpg',cv2.resize(pr.clip(0,255).astype(np.uint8),None,fx=.8,fy=.8))
# 预览：窗洞处填窗外
bgp=np.zeros_like(o);sc=2.0
q=cv2.resize(pr.astype(np.float32),None,fx=sc,fy=sc)[:1020];bgp[400:1420,:4096]=q[:,:4096]
v=mix(o,bgp,hole).clip(0,255).astype(np.uint8)
cv2.imwrite('p3s.jpg',cv2.resize(v,None,fx=.45,fy=.45,interpolation=cv2.INTER_AREA))
cv2.imwrite('flat.png',v)
rgba=np.dstack([o,(1-hole)*255]).clip(0,255).astype(np.uint8);cv2.imwrite('day_pano.webp',rgba,[cv2.IMWRITE_WEBP_QUALITY,92])
src_=cv2.imread('day.jpg')[318:690,700:1357];cv2.imwrite('ch2_a.jpg',cv2.resize(src_,(1272,720),interpolation=cv2.INTER_CUBIC),[1,92])
