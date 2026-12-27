#!/bin/sh
# From the repository root, run with sh before assembling androidTest.
# Select with am instrument -e modes dualMP4,dualHLS,dualDASH ...
# Synthetic tones only. The test checks metadata and selection, never speech.
set -eu
cd app/src/androidTest/assets
ffmpeg -y -v error -i long.mp4 -f lavfi -i sine=frequency=440 -f lavfi -i sine=frequency=880 \
  -map 0:v -map 1:a -map 2:a -t 22 -c:v copy -c:a aac -b:a 32k -movflags faststart \
  -metadata:s:a:0 language=ita -metadata:s:a:1 language=eng \
  -disposition:a:0 default -disposition:a:1 0 dual.mp4
ffmpeg -y -v error -i dual.mp4 -map 0 -c copy -f dash -seg_duration 2 \
  -init_seg_name 'dual-init-$RepresentationID$.m4s' -media_seg_name 'dual-part-$RepresentationID$-$Number$.m4s' \
  -adaptation_sets "id=0,streams=v id=1,streams=1 id=2,streams=2" dual.mpd
ffmpeg -y -v error -i dual.mp4 -map 0 -c copy -f hls -hls_time 2 -hls_list_size 0 \
  -var_stream_map 'v:0,agroup:dialogue a:0,agroup:dialogue,language:ita,default:yes a:1,agroup:dialogue,language:eng,default:no' \
  -master_pl_name dual.m3u8 dual_%v.m3u8
ffmpeg -y -v error -i dual.mp4 -map 0:v -map 0:a:0 -c copy -movflags faststart dual-italian.mp4
