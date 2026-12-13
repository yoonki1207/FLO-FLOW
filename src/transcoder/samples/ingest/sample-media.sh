#!/usr/bin/env bash
# Shared by deliver.sh and drop.sh. Build all media locally in their temporary directory.

# Draw the same landscape in four seasons for 사계. Each row of the palette holds the
# colours of the sky, distant hills and foreground. FFmpeg encodes the PPM as PNG or JPEG.
make_cover() {
  awk 'BEGIN {
    sky[0]="248 184 163"; hills[0]="198 101 117"; land[0]="107 53 89"
    sky[1]="121 209 198"; hills[1]="26 143 146";  land[1]="19 74 96"
    sky[2]="251 170 71";  hills[2]="213 81 52";   land[2]="125 40 65"
    sky[3]="161 183 224"; hills[3]="82 116 175";  land[3]="34 53 105"
    print "P3\n768 768\n255"
    for (x=0; x<768; x++) {
      far[x] = 385 + 54*sin(x/68) + 24*cos(x/41)
      near[x] = 530 + 73*cos(x/95) + 20*sin(x/56)
    }
    for (y=0; y<768; y++) for (x=0; x<768; x++) {
      season = int(x/192)
      if (y >= near[x]) print land[season]
      else if (y >= far[x]) print hills[season]
      else if ((x-384)^2 + (y-275)^2 < 167^2) print "255 247 214"
      else print sky[season]
    }
  }' | ffmpeg -nostdin -v error -y -f image2pipe -c:v ppm -i pipe:0 -frames:v 1 \
       -vf "noise=alls=10:allf=u" "$1"
}

# Other files are 3-second tones. The worker rejects the ADPCM track in the sample.
# -nostdin keeps ffmpeg from consuming the next name in the calling loop.
make_resource() {
  case "$1" in
    *.png|*.jpg|*.jpeg) make_cover "$WORK/$1" ;;
    *adpcm*) ffmpeg -nostdin -v error -y -f lavfi -i "sine=frequency=440:duration=3" -c:a adpcm_ms "$WORK/$1" ;;
    *) ffmpeg -nostdin -v error -y -f lavfi -i "sine=frequency=440:duration=3" "$WORK/$1" ;;
  esac
}
