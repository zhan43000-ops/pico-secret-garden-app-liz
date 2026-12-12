"""整理图标：分文件夹存 PNG / SVG，生成浅色、深色两种底的总览图。由 export_icons.sh 调用。"""
import glob,os,re,shutil,sys
from PIL import Image,ImageDraw,ImageFont
src,out=sys.argv[1:3]; root=os.path.join(os.path.dirname(os.path.abspath(__file__)),'..')
kt=open(root+'/app/src/main/java/com/example/secretgarden/Glass.kt',encoding='utf8').read()
icons=re.findall(r'^\s+([A-Z]+)\("([^"]+)", "([^"]+)"\),',kt,re.M)
for d in ('svg','round','tap','cards','app'): os.makedirs(f'{out}/{d}',exist_ok=True)
for n,_,d in icons:
    open(f'{out}/svg/{n.lower()}.svg','w').write(f'<svg xmlns="http://www.w3.org/2000/svg" width="96" height="96" viewBox="0 0 24 24" fill="none" stroke="#14231A" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"><path d="{d}"/></svg>\n')
for f in sorted(glob.glob(src+'/*.png')):
    b=os.path.basename(f); d='round' if b.startswith('icon_') else 'cards' if b.startswith(('card_','popup_')) else 'tap'
    shutil.copy(f,f'{out}/{d}/'+(b[5:] if d=='round' else b))
res=root+'/app/src/main/res/'
shutil.copy(res+'mipmap-xxxhdpi/ic_spatial_launcher.png',out+'/app/app_icon.png')
for i in (0,1): shutil.copy(res+f'drawable/icon_3d_layer_{i}.png',out+f'/app/app_icon_3d_layer_{i}.png')
font=lambda s:ImageFont.truetype('/System/Library/Fonts/PingFang.ttc' if os.path.exists('/System/Library/Fonts/PingFang.ttc') else '/System/Library/Fonts/STHeiti Medium.ttc',s)
W=2000; bg=Image.open(root+'/app/src/main/assets/reality/garden_view.jpg').convert('RGB')
from PIL import ImageFilter
H=2960; sheet=bg.resize((H,H)).filter(ImageFilter.GaussianBlur(60)).crop(((H-W)//2,0,(H-W)//2+W,H)); dr=ImageDraw.Draw(sheet)
def put(f,x,y,w):
    im=Image.open(f).convert('RGBA'); im=im.resize((w,round(im.height*w/im.width)),Image.LANCZOS); sheet.paste(im,(x,y),im); return im.height
def head(t,y): dr.text((70,y),t,font=font(40),fill='white')
head('圆形图标',50)
for i,(n,t,_) in enumerate(icons):
    x=60+(i%8)*236; y=120+(i//8)*280; put(f'{out}/round/{n.lower()}.png',x,y,220); dr.text((x+110,y+226),t,font=font(28),fill='white',anchor='mt')
head('带文字的图标与状态',710)
for i,n in enumerate(['tap_board','tap_boat_far','tap_vortex','tap_train','tap_room','tap_stay']): put(f'{out}/tap/{n}.png',60+i*316,780,300)
for i,n in enumerate(['label_searching','label_aligning','label_done']): put(f'{out}/tap/{n}.png',60+i*630,1110,600)
head('提示牌与弹窗',1270)
put(out+'/cards/card_garden.png',60,1340,920); put(out+'/cards/card_chapter2.png',1020,1340,920)
for i,n in enumerate(['card_again','card_dock','card_swim','card_boat']): put(f'{out}/cards/{n}.png',60+(i%2)*960,1940+(i//2)*240,920)
put(out+'/cards/popup_return.png',60,2430,720); put(out+'/cards/popup_room.png',820,2430,720); put(out+'/app/app_icon.png',1640,2500,280); dr.text((1780,2800),'应用图标',font=font(28),fill='white',anchor='mt')
sheet.save(out+'/总览.png'); print(len(icons),'icons ->',out)
