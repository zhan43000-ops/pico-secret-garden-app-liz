const model=__DATA__;
function decode(s,typ){return new typ(Uint8Array.from(atob(s),x=>x.charCodeAt(0)).buffer)}
const ids=decode(model.tri,Uint16Array),surface=document.createElement('canvas');
surface.width=800;surface.height=748;
let gl=surface.getContext('webgl',{antialias:true,preserveDrawingBuffer:true,alpha:true,premultipliedAlpha:false});
const pg=gl.createProgram();
function shader(type,s){let v=gl.createShader(type);gl.shaderSource(v,s);gl.compileShader(v);if(!gl.getShaderParameter(v,gl.COMPILE_STATUS))throw Error(gl.getShaderInfoLog(v));gl.attachShader(pg,v)}
shader(gl.VERTEX_SHADER,`precision highp float;
attribute vec3 mesh,normal;attribute float height;
uniform mat3 r; uniform vec3 offset; uniform float size;
varying vec3 norm; varying float h;
void main(){vec3 a=r*mesh*size+offset; float k=740.-a.z;
gl_Position=vec4(a.x*3.7,a.y*(740./187.),-a.z,k);
norm=r*normal;h=height;}`);
shader(gl.FRAGMENT_SHADER,`precision highp float;
varying vec3 norm; varying float h;
void main(){
vec3 n=normalize(norm);if(n.z<0.)n=-n;
float edge=pow(1.-abs(n.z),2.);
float lighting=.59+.41*dot(n,normalize(vec3(-.5,.72,.48)));
float finger=smoothstep(44.,161.,h);
float rim=.48*edge;
float tip=smoothstep(116.,166.,h);
float a=clamp(.13+.13*lighting+.42*finger+.26*tip+rim,0.,.98)*smoothstep(-62.,34.,h);
float k=.26+.49*lighting+.24*tip+.28*edge;
vec3 tint=mix(vec3(.61,.79,.76),vec3(1.,.992,.943),.27+finger*.56+.15*edge);
gl_FragColor=vec4(tint*k,a);}`);
gl.linkProgram(pg);gl.useProgram(pg);gl.enable(gl.DEPTH_TEST);gl.depthFunc(gl.LEQUAL);
function buffer(kind,a,usage=gl.STATIC_DRAW){let b=gl.createBuffer();gl.bindBuffer(kind,b);gl.bufferData(kind,a,usage);return b}
buffer(gl.ELEMENT_ARRAY_BUFFER,ids);
const base=Float32Array.from(decode(model.base,Int16Array),x=>x*.01),vert=new Float32Array(base.length),normal=new Float32Array(base.length);
function attr(name,a,n){let b=buffer(gl.ARRAY_BUFFER,a,gl.DYNAMIC_DRAW),l=gl.getAttribLocation(pg,name);gl.enableVertexAttribArray(l);gl.vertexAttribPointer(l,n,gl.FLOAT,false,0,0);return b}
let vbo=attr('mesh',vert,3),nbo=attr('normal',normal,3);
attr('height',Float32Array.from({length:base.length/3},(_,i)=>base[3*i+1]),1);
for(let key of ['Open','Grab','Flat','Pinch'])model[key]=model[key].map(([data,j])=>Float32Array.from(decode(data,Int16Array),x=>x*.01));
function update(b,a){gl.bindBuffer(gl.ARRAY_BUFFER,b);gl.bufferSubData(gl.ARRAY_BUFFER,0,a)}
const uni=n=>gl.getUniformLocation(pg,n);
function human(side,X,Y,Z,size,roll,pitch,yaw,pose,amount){
 let set=[base,...model[pose]],q=clamp(amount)*(set.length-1),id=min(set.length-2,Math.floor(q)),u=q-id,one=set[id],two=set[id+1];
 for(let k=0;k<base.length;k++)vert[k]=one[k]+u*(two[k]-one[k]);
 normal.fill(0);
 for(let k=0;k<ids.length;k+=3){
 let a=3*ids[k],b=3*ids[k+1],c=3*ids[k+2],x=vert[b]-vert[a],y=vert[b+1]-vert[a+1],z=vert[b+2]-vert[a+2],h=vert[c]-vert[a],j=vert[c+1]-vert[a+1],l=vert[c+2]-vert[a+2];
 let i=y*l-z*j,m=z*h-x*l,n=x*j-y*h;
 for(let s=k;s<k+3;s++){let a=3*ids[s];normal[a]+=i;normal[a+1]+=m;normal[a+2]+=n}
 }
 for(let i=0;i<normal.length;i+=3){let l=sqrt(normal[i]**2+normal[i+1]**2+normal[i+2]**2)||1;normal[i]/=l;normal[i+1]/=l;normal[i+2]/=l}
 update(vbo,vert);update(nbo,normal);
 let cr=cos(roll),sr=sin(roll),cp=cos(pitch),sp=sin(pitch),cf=cos(yaw),sf=sin(yaw);
 function rotate(x,y,z){let a=side*(x*cf+z*sf),b=z*cf-x*sf,h=y*cp-b*sp,k=y*sp+b*cp;return [a*cr+h*sr,h*cr-a*sr,k]}
 function eye(x,y,z){let u=x*cy+z*sy,w=z*cy-x*sy;return [u,y*ct+w*st,w*ct-y*st]}
 let basis=[[1,0,0],[0,1,0],[0,0,1]].flatMap(p=>eye(...rotate(...p)));
 gl.uniformMatrix3fv(uni('r'),false,basis);gl.uniform3fv(uni('offset'),eye(X-200,188-Y,Z));gl.uniform1f(uni('size'),size);
 gl.drawElements(gl.TRIANGLES,ids.length,gl.UNSIGNED_SHORT,0);
 return (x,y,z)=>{let [a,b,c]=rotate(x,y,z);return camera(X+size*a,Y-size*b,Z+size*c)}
}
function drawHands(occ=false){
 g.save();g.globalCompositeOperation='source-over';g.globalAlpha=1;if(occ){g.globalCompositeOperation="destination-out";for(let z=0;z<10;z++)g.drawImage(surface,0,0,400,374);g.globalCompositeOperation="source-over"}g.drawImage(surface,0,0,400,374);g.restore()
}
