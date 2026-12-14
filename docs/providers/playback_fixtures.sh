#!/bin/sh
set -eu
cd app/src/androidTest/assets
ffmpeg -y -v error -f lavfi -i 'testsrc=size=128x72:rate=12:duration=24' -pix_fmt yuv420p -threads 1 -c:v libx264 -crf 36 -g 24 -sc_threshold 0 -movflags faststart long.mp4
ffmpeg -y -v error -i long.mp4 -c copy -hls_time 2 -hls_list_size 0 -f hls film.m3u8
ffmpeg -y -v error -i long.mp4 -c copy -seg_duration 2 -f dash film.mpd
ffmpeg -y -v error -f lavfi -i 'anullsrc=channel_layout=stereo:sample_rate=44100' -t 15 -c:a aac -movflags faststart audio.mp4
