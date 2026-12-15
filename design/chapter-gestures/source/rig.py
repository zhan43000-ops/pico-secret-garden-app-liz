from raw import *
P=local(np.vstack((bones,V)));B=P[:25].astype(float);V0=P[25:].astype(float)
_,ids,inv=np.unique(V.round(3),axis=0,return_index=True,return_inverse=True)
F=inv.reshape(-1)[F];wrist=V0[ids];rim=np.argsort(wrist[:,1]-.32*wrist[:,2])[:20];F=F[~np.all(np.isin(F,rim),axis=1)]
rim=rim[np.argsort(np.arctan2(wrist[rim,2],wrist[rim,0]))]
print('rim',len(rim),wrist[rim].round())
def frame(a,axis):
 y=unit(a);z=unit(np.cross(axis,y));return np.stack([np.cross(y,z),y,z],axis=1)
def spin(a,b):
 a,b=unit(a),unit(b);x,y,z=np.cross(a,b);m=np.array([[0,-z,y],[z,0,-x],[-y,x,0]])
 return np.eye(3)+m+m@m/(1+np.dot(a,b))
def deform(ref,t,kind):
 pos=B.copy();mat=np.tile(np.eye(3),(25,1,1))
 for root,end in [(6,9),(11,14),(16,19),(21,24),(1,4)]:
  for k in range(root,end):
   d=B[k+1]-B[k];want=ref[k+1]-ref[k]
   if kind in ('Pinch','Grab','Open') and root==1:want=ref[k+1]-ref[k] if k!=1 else ref[2]-B[1]
   if kind=='Open' and root in (11,16,21):want=d*.69+unit(want)*np.linalg.norm(d)*.31
   if kind=='Pinch' and root in (11,16,21):want=d*.23+unit(want)*np.linalg.norm(d)*.77
   if kind=='Flat':want=unit(want)*.77+unit(d)*.23
   if root==1:
    if kind in ('Grab','Pinch'):
     target=np.array([-15.,103.,-71.]) if kind=='Pinch' else np.array([-8.,93.,-58.])
     want=[np.array([-12,26,-23]),np.array([9,23,-19]),target-np.array([-28,86,-63])][k-1]
   a=unit(d);b=unit(want);ang=np.arccos(np.clip(a@b,-1,1))
   goal=unit(a*(1-t)+b*t) if ang<.05 else (np.sin((1-t)*ang)*a+np.sin(t*ang)*b)/np.sin(ang)
   mat[k]=frame(goal,[1,0,0])@frame(d,[1,0,0]).T if root!=1 else spin(d,goal)
   pos[k+1]=pos[k]+goal*np.linalg.norm(d)
  mat[end]=mat[end-1]
 if kind=='Pinch':
  a=pos[9];b=pos[4];desired=a+np.array([-4,-10,1])
  correction=(desired-b)*t
  for k in (1,2,3):
   old=pos[k+1]-pos[k];pos[k+1:5]+=correction/3
   mat[k]=spin(old,pos[k+1]-pos[k])@mat[k]
  mat[4]=mat[3]
 v=(W[:,:,None]*(np.einsum('ijkl,ijl->ijk',mat[J],V0[:,None,:]-B[J])+pos[J])).sum(axis=1)[ids]
 if t==1:print(kind,pos[[4,9,14]].round())
 return v,pos
faces=list(F);n=len(ids)
for r in range(4):
 top=rim if r==0 else np.arange(n+(r-1)*len(rim),n+r*len(rim))
 low=np.arange(n+r*len(rim),n+(r+1)*len(rim))
 for k in range(len(top)):
  a,b,c,d=top[k-1],top[k],low[k-1],low[k];faces.extend([[a,b,c],[c,b,d]])
faces=np.array(faces);base=V0[ids]
def ext(v):
 extra=[]
 for i in range(4):
  e=v[rim].copy();e[:,1]=-29-i*30;e[:,0]*=1.03+i*.1;e[:,2]*=1.06+i*.11;extra.extend(e)
 return np.vstack((v,extra))
from collections import defaultdict
nb=defaultdict(set)
for a,b,c in faces:nb[a].update([b,c]);nb[b].update([a,c]);nb[c].update([a,b])
lookup={};tri=[]
for a,b,c in faces:
 L=[]
 for i,k in ((a,b),(b,c),(c,a)):
  key=tuple(sorted((i,k)))
  if key not in lookup:lookup[key]=len(nb)+len(lookup)
  L.append(lookup[key])
 u,v,w=L;tri.extend([[a,u,w],[u,b,v],[v,c,w],[u,v,w]])
pair=np.array(list(lookup));tri=np.array(tri)
def smooth(x):
 y=x.copy()
 for i,l in nb.items():y[i]=.65*x[i]+.35*x[list(l)].mean(0)
 return np.vstack((y,(x[pair[:,0]]+x[pair[:,1]])*.5))
def encode(x,dtype):return base64.b64encode(x.astype(dtype).tobytes()).decode()
data={'tri':encode(tri,'<u2'),'base':encode(np.round(smooth(ext(base))*100),'<i2')}
for kind in ['Flat','Open','Pinch','Grab']:
 levels=[1] if kind=='Flat' else [.36,.69,1]
 data[kind]=[]
 for t in levels:
  v,pos=deform(get(kind),t,kind)
  data[kind].append([encode(np.round(smooth(ext(v))*100),'<i2'),pos.round(2).tolist()])
json.dump(data,open('hand.json','w'))
