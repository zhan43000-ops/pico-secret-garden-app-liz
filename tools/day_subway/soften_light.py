# 光斑柔化（12-12 用户觉得夸张）：硬边的碎块 → 大片柔和的树影，亮度约为原来的四成
import numpy as np
from PIL import Image
from PIL import ImageFilter
import sys
p=sys.argv[1]; im=np.asarray(Image.open(p).convert('RGBA')); a=im[...,3].astype(np.float32)/255; h,w=a.shape; cut=372
def blur(x,s): return np.asarray(Image.fromarray((np.hstack([x]*3)*255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(s)),np.float32)[:,w:2*w]/255
top=a[:cut]; soft=.72*blur(top,20)+.28*blur(top,7)
fy=np.clip(np.arange(cut)/90,0,1)*np.clip((cut-1-np.arange(cut))/70,0,1); soft*=(fy*fy*(3-2*fy))[:,None]
bot=a[cut:]; b=.5*np.repeat(bot.mean(1,keepdims=True),w,1)+.5*blur(bot,9)
o=np.dstack([np.full((h,w),255),np.full((h,w),226),np.full((h,w),176),np.vstack([soft,b])*.42*255]).clip(0,255).astype(np.uint8)
Image.fromarray(o).save(p)
