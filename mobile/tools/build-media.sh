#!/bin/bash
# 图片和声音：从应用素材转成手机网页用的小体积版本（webp / mp3）
set -e; cd "$(dirname "$0")/.."; A=../app/src/main/assets; I=public/img; S=public/audio; mkdir -p $I $S
w(){ ffmpeg -loglevel error -y -i "$1" -vf "scale=$3:-2:flags=lanczos" -f image2pipe -c:v png - | cwebp -quiet -q ${4:-80} -alpha_q 85 -o $I/$2.webp -- - & }
w $A/subway/pano_full.jpg pano 3072 80; w $A/subway/day_pano.webp day_pano 3072 80; w $A/subway/pano_surround.jpg surround 512; w $A/subway/day_surround.jpg day_surround 512
w $A/subway/day_trees.png day_trees 1536 76; w $A/subway/day_sky.jpg day_sky 1024; w $A/subway/day_light.png day_light 768
w $A/subway/book_cover.jpg cover 768; w $A/subway/book_page1.jpg page1 768; w $A/subway/book_page2.jpg page2 768; w $A/subway/ch1_a.jpg ch1 960; w $A/subway/ch2_a.jpg ch2 960
w $A/subway/hand_l.png hand_l 436; w $A/subway/hand_r.png hand_r 508; w $A/subway/hand_day_l.png hand_day_l 480; w $A/subway/hand_day_r.png hand_day_r 640
w $A/hints/chapter1.png chapter1 1200 86; w $A/hints/chapter2.png chapter2 1200 86; w $A/garden/sky_dome.jpg sky_dome 2048; w ../docs/media/key-visual.jpg key 1280 84
w ../design/garden-map/parts/terrain.png map 760; w $A/reality/garden_view.jpg garden_view 768; wait
m(){ ffmpeg -loglevel error -y -i "$1" -c:a libmp3lame -b:a $3 $S/$2.mp3 & }
m $A/audio/garden/garden_loop.wav garden 64k; m $A/audio/garden/calm_loop.wav calm 64k; m $A/audio/day_loop.wav day 64k; m $A/audio/day_air.wav air 64k; m $A/audio/announce_zh.wav announce 48k
for f in $A/audio/garden/*.wav; do n=$(basename $f .wav); case $n in *_loop) ;; *) m $f $n 64k;; esac; done; wait
