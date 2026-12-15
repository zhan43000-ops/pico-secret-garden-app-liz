function render(d,i,t){
 setup(d);time=t;let phase=t*T/3;
 gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);
 if(i<2){
  for(let side of [-1,1]){
  let a=phase+(side===1?Math.PI:0),reach=i===0?cos(a):-cos(phase),pull=i===0?sin(a):sin(phase);
  let x=200+side*(i===0?108+10*pull:101+5*reach),y=i===0?249-34*reach+13*pull:262-18*reach,z=-(i===0?100:147)*reach;
  guide(u=>camera(200+side*((i===0?158:158)+10*sin(u*3.14)),i===0?112+126*u:257-143*u,i===0?80-140*u:65-155*u),i===0?(1-reach)/2:(1+reach)/2,i===0?.32+.68*clamp(.5+.65*pull):.88);
  human(side,x,y,z,1.02,-side*(i===0?.21+.095*pull:.15),i===0?-.47-.17*reach-.12*pull:-.24+.19*reach,i===0?.60+.18*pull:.14,i===0?'Open':'Flat',i===0?.54+.32*reach:.72+.16*reach)
  }drawHands()
 }else if(i===2){
 let u=(t%6)/6,grip=ramp(u,.035,.23)*(1-ramp(u,.433,.55)),load=ramp(u,.23,.38),cast=ramp(u,.37,.53),back=ramp(u,.64,.96),f=arc(u,.465,.84);
 let X=99-24*load+77*cast-53*back,Y=267+32*load-77*cast+45*back;
 let p=human(-1,X,Y,31*load-107*cast+76*back,1.13,.25-.24*load+.56*cast-.32*back,.035-.52*(cast-back),1.03+.06*grip-.45*(cast-back),'Pinch',grip);
 let grab=p(-12,113,-70),release=camera(243,139,-114),rest=camera(216,161,-28),flight=camera(241+135*f,144-165*sin(f*2.30)+105*f,-108-133*f);
 let c=ramp(u,.07,.215),m=ramp(u,.433,.49),reset=ramp(u,.845,.92);
 let [px,py,k]=rest.map((v,i)=>mix(mix(mix(v,grab[i],c),flight[i],m),v,reset));
 let angle=-.17+.59*cast+1.83*f-2.42*reset;
 guide(q=>camera(248+133*q,133-294*q+293*q*q,-108-133*q),f,.79);
 drawHands();
 flower(px-sin(angle)*22*k,py+cos(angle)*22*k,82*k,angle,26*k,1-ramp(u,.75,.84)+ramp(u,.92,.999))
 }else{
 let a=sin(phase),swing=.51*a;
 let project=human(1,228+6*a,294+7*cos(phase*2),18*cos(phase),1.15,swing+.06,-.56,1.78,'Grab',.93);
 let p=project(-7,69,-32);
 let angle=swing-.15;
 for(let j=-2;j<=2;j++){let ang=angle+j*.315,len=(101-abs(j)*10)*p[2];
 flower(p[0]+j*1.6+30*sin(angle),p[1]-30*cos(angle),len,ang,(19+(2-abs(j))*3)*p[2],1,abs(j)===1)}
 for(let j=-1;j<2;j++){g.strokeStyle='#bed89191';g.lineWidth=2;g.beginPath();g.moveTo(p[0]+3*j+32*sin(angle),p[1]-32*cos(angle));g.lineTo(p[0]+j*4-69*sin(angle),p[1]+65*cos(angle));g.stroke()}
 drawHands(true);
 for(let j=0;j<6;j++){let u=(t/3+j/6)%1,sign=j%2?1:-1,launch=sin(phase-u*T);
 let pp=camera(197+launch*90+sign*u*102,117-80*u+71*u*u+17*sin(j*11),-85*u);
 daisy(pp[0],pp[1],10-5*u,t+j,ramp(u,0,.17)*(1-ramp(u,.58,1)),j%3===0)}
 }
}
