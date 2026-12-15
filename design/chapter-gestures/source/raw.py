import numpy as np,json,struct,base64
b=open('right.glb','rb').read();e=20+struct.unpack_from('<I',b,12)[0];j=json.loads(b[20:e])
def acc(i):
 a=j['accessors'][i];v=j['bufferViews'][a['bufferView']];n=a['count'];return np.frombuffer(b,dtype={5126:'f',5123:'H',5121:'B'}[a['componentType']],count=n*{'SCALAR':1,'VEC3':3,'VEC4':4,'MAT4':16}[a['type']],offset=e+8+v.get('byteOffset',0)+a.get('byteOffset',0)).reshape(n,-1)
V=acc(0)*1000;J=acc(3);W=acc(4);F=acc(5).reshape(-1,3);bones=np.linalg.inv(acc(j['skins'][0]['inverseBindMatrices']).reshape(-1,4,4).transpose(0,2,1))[:,:3,3]*1000
if __name__=='__main__':
 print(j['skins'][0],bones.round(1),V.min(0),V.max(0))
 for n in ['Pinch','Grab','Open']:
  a=json.load(open(n+'.json'));print(a.keys());print(str(a)[:350])
def unit(x):return x/np.linalg.norm(x)
def local(x):
 x=x-x[0];v=unit(x[11]);w=unit(np.cross(x[21]-x[6],v));u=np.cross(v,w)
 q=x@np.stack([u,v,w]).T
 if q[1,2]>0:q[:,2]*=-1
 return q
def get(name):
 return local(np.array([list(a['pose']['position'].values()) for a in json.load(open(name+'.json'))['items'] if a['joint'] not in ('None','Palm')])*1000)
