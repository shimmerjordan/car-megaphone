#!/system/bin/sh
# 假的高德车机版：照它往外发的广播，走一段编出来的路。路名、距离、时间都是编的。
#   MSYS_NO_PATHCONV=1 adb push drive.sh /data/local/tmp/drive.sh
#   adb shell "sh /data/local/tmp/drive.sh all"      可以只走一段：cruise start left motorway exit round end odd
# 第二个词是收广播的应用
PART=${1:-all}
P=${2:-com.cockpitlab.car}
ALL=8200
ALLT=1080

b() { k=$1; shift; am broadcast -a AUTONAVI_STANDARD_BROADCAST_SEND -p "$P" --ei KEY_TYPE "$k" "$@" >/dev/null; }
say() { echo "== $*"; }
want() { [ "$PART" = all ] || [ "$PART" = "$1" ]; }

# state <EXTRA_STATE>
state() { b 10019 --ei EXTRA_STATE "$1" --ei EXTRA_STATUS_DETAILS 0; }

# guide <NEW_ICON> <ICON> <m to turn> <s to turn> <m left> <s left> <road now> <next road> <limit> <speed> [more extras: a later value wins]
guide() {
  ni=$1; ic=$2; sd=$3; st=$4; rd=$5; rt=$6; cur=$7; nxt=$8; lim=$9; shift 9; spd=$1; shift
  b 10001 --ei TYPE 0 --ei NEW_ICON "$ni" --ei ICON "$ic" --ei SEG_REMAIN_DIS "$sd" --ei SEG_REMAIN_TIME "$st" \
    --ei ROUTE_REMAIN_DIS "$rd" --ei ROUTE_REMAIN_TIME "$rt" --ei ROUTE_ALL_DIS $ALL --ei ROUTE_ALL_TIME $ALLT \
    --es CUR_ROAD_NAME "$cur" --es NEXT_ROAD_NAME "$nxt" --ei LIMITED_SPEED "$lim" --ei CUR_SPEED "$spd" --ei CAR_DIRECTION 270 \
    --ei CAMERA_DIST -1 --ei CAMERA_TYPE -1 --ei CAMERA_SPEED -1 --ei CAMERA_INDEX -1 --ez cameraPenalty false --ez newCamera false \
    --ei SAPA_DIST -1 --ei SAPA_TYPE -1 --ei SAPA_NUM 0 --es SAPA_NAME "" --ei NEXT_SAPA_DIST -1 --ei NEXT_SAPA_TYPE -1 --es NEXT_SAPA_NAME "" \
    --ei ROAD_TYPE 7 --ei ROUNG_ABOUT_NUM 0 --ei ROUND_ALL_NUM 0 --ei TRAFFIC_LIGHT_NUM 6 --ei routeRemainTrafficLightNum 6 \
    --ei NEXT_NEXT_TURN_ICON 0 --es NEXT_NEXT_ROAD_NAME "" --ei NEXT_SEG_REMAIN_DIS 0 --ei NEXT_SEG_REMAIN_TIME 0 \
    --es EXIT_NAME_INFO "" --es EXIT_DIRECTION_INFO "" --es ETA_TEXT "18:05" --es endPOIName "软件园" "$@"
}

# light on the route:   light <dir: 0 u-turn 1 left 2 right 4 straight> <status: 1 red 4 green, other yellow> <seconds> [greenLightLastSecond]
light() { b 60073 --ei trafficLightStatus "$2" --ei dir "$1" --ei redLightCountDownSeconds "$3" --ei waitRound 0 --ei greenLightLastSecond "${4:-0}"; }

# lights while cruising (modified builds): cruise <count> <json>    dir: 0 u-turn 1 left 2 straight 3 right; status: 0 red, 1/2/4 green
cruise() { b 60073 --ei trafficLightStatus 0 --ei dir 2 --ei redLightCountDownSeconds 0 --ei waitRound 0 --es lightsData "$2" --ei lightsCount "$1"; }
cruise_off() { b 60073 --es lightsData "[]" --ei lightsCount 0 --ez clearLights true --ez EXTRA_CLEAR_LIGHTS true; }

# lanes <code>...    left to right; a leading + marks the advised lane:  lanes +16 +16 0 0 4        lanes off: no lanes
lanes() {
  if [ "$1" = off ]; then b 13012 --es EXTRA_DRIVE_WAY '{"drive_way_enabled":false,"drive_way_size":0,"drive_way_info":[]}'; return; fi
  j=; n=0
  for c in "$@"; do
    adv=false; case $c in +*) adv=true; c=${c#+};; esac
    [ $n -gt 0 ] && j="$j,"
    j="$j{\"drive_way_number\":$n,\"drive_way_lane_Back_icon\":\"$c\",\"drive_way_lane_Extended\":\"0\",\"trafficLaneAdvised\":$adv,\"trafficLaneExtendedNew\":0,\"trafficLaneType\":0}"
    n=$((n + 1))
  done
  b 13012 --es EXTRA_DRIVE_WAY "{\"drive_way_enabled\":true,\"drive_way_size\":$n,\"drive_way_info\":[$j]}"
}

# bar <metres left> <status:metres>...    0 unknown 1 smooth 2 slow 3 jam 4 heavy jam 5 very smooth
bar() {
  left=$1; shift; j=; n=0
  for s in "$@"; do
    c=${s%%:*}; d=${s#*:}
    [ $n -gt 0 ] && j="$j,"
    j="$j{\"tmc_segment_number\":$n,\"tmc_status\":\"$c\",\"tmc_segment_distance\":\"$d\",\"tmc_traveltime\":$((d / 8)),\"tmc_segment_percent\":\"$((d * 100 / left))\"}"
    n=$((n + 1))
  done
  b 13011 --es EXTRA_TMC_SEGMENT "{\"tmc_segment_enabled\":true,\"total_distance\":$ALL,\"residual_distance\":$left,\"finish_distance\":$((ALL - left)),\"tmc_segment_size\":$n,\"tmc_info\":[$j]}"
}
bar_off() { b 13011 --es EXTRA_TMC_SEGMENT '{"tmc_segment_enabled":false,"total_distance":0,"residual_distance":0,"finish_distance":0,"tmc_segment_size":0,"tmc_info":[]}'; }

if want cruise; then
  say "map app starts, cruise without a route"
  state 0; state 1
  guide 0 0 0 0 0 0 学院路 "" 60 42 --ei TYPE 2 --ei CAMERA_DIST 320 --ei CAMERA_TYPE 2 --ei CAMERA_SPEED 0 --ei CAMERA_INDEX 0
  b 60021 --es curRoadName 学院路
  say "two lights: straight red 12, left red 30"
  cruise 2 '[{"status":0,"countdown":12,"dir":2,"waitNum":0,"showType":1},{"status":0,"countdown":30,"dir":1,"waitNum":0,"showType":1}]'
  sleep 6
  cruise 2 '[{"status":0,"countdown":5,"dir":2,"waitNum":0,"showType":1},{"status":0,"countdown":23,"dir":1,"waitNum":0,"showType":1}]'
  sleep 6
  say "straight turns green"
  cruise 2 '[{"status":1,"countdown":25,"dir":2,"waitNum":0,"showType":1},{"status":0,"countdown":16,"dir":1,"waitNum":0,"showType":1}]'
  sleep 4
  cruise_off
fi

if want start; then
  say "route found, navigation starts"
  state 5; state 6; state 8
  guide 2 2 860 95 8200 1080 学院路 北四环西路 60 48 --ei NEXT_NEXT_TURN_ICON 5 --es NEXT_NEXT_ROAD_NAME 京藏高速 --ei NEXT_SEG_REMAIN_DIS 1400 --ei NEXT_SEG_REMAIN_TIME 130
  bar 8200 1:3000 2:1200 3:600 4:300 1:3100
  sleep 3
fi

if want left; then
  say "left turn with lanes, red-light camera, red 20 to green"
  guide 2 2 420 60 7760 1040 学院路 北四环西路 60 45 --ei NEXT_NEXT_TURN_ICON 5 --es NEXT_NEXT_ROAD_NAME 京藏高速 --ei NEXT_SEG_REMAIN_DIS 1400 --ei CAMERA_DIST 380 --ei CAMERA_TYPE 2 --ei CAMERA_SPEED 0 --ei CAMERA_INDEX 0
  lanes +16 +16 0 0 4
  sleep 3
  guide 2 2 150 45 7490 1010 学院路 北四环西路 60 22 --ei CAMERA_DIST 110 --ei CAMERA_TYPE 2 --ei CAMERA_SPEED 0 --ei CAMERA_INDEX 0
  light 1 1 20
  sleep 5
  guide 2 2 40 30 7380 995 学院路 北四环西路 60 0
  light 1 1 14
  sleep 10
  light 1 1 3
  sleep 4
  say "green 25, then yellow"
  light 1 4 25
  sleep 3
  guide 2 2 10 3 7350 985 学院路 北四环西路 60 18
  sleep 2
  light 1 2 3
  sleep 2
  lanes off
fi

if want motorway; then
  say "ramp to the motorway, speed camera, average-speed section, service area"
  guide 5 5 600 40 6900 900 北四环西路 京藏高速 80 72 --ei ROAD_TYPE 6 --ei CAMERA_DIST 350 --ei CAMERA_TYPE 0 --ei CAMERA_SPEED 80 --ei CAMERA_INDEX 0 --ez cameraPenalty true --ei routeRemainTrafficLightNum 2
  bar 6900 1:2600 2:900 1:3400
  sleep 3
  guide 5 5 120 8 6420 860 北四环西路 京藏高速 80 70 --ei ROAD_TYPE 6 --ei routeRemainTrafficLightNum 2
  sleep 3
  guide 66 5 3100 118 5600 700 京藏高速 科技路 100 104 --ei ROAD_TYPE 0 --ei SAPA_DIST 1800 --ei SAPA_TYPE 0 --ei SAPA_NUM 1 --es SAPA_NAME 清河服务区 --es SAPA_DIST_AUTO 1.8公里 --ei routeRemainTrafficLightNum 2
  b 12110 --ei EXTRA_STATE 1 --ei CAMERA_TYPE 0 --ei LIMITED_SPEED 100 --ei AVERAGE_SPEED 98 --ef INTERVAL_DISTANCE 2400 --es INTERVAL_DISTANCE_TEXT 2.4公里 --ef START_DISTANCE 0 --es START_DISTANCE_TEXT 0米 --ef END_DISTANCE 2400 --es END_DISTANCE_TEXT 2.4公里
  sleep 4
  b 12110 --ei EXTRA_STATE 1 --ei CAMERA_TYPE 0 --ei LIMITED_SPEED 100 --ei AVERAGE_SPEED 102 --ef INTERVAL_DISTANCE 2400 --es INTERVAL_DISTANCE_TEXT 2.4公里 --ef START_DISTANCE 1300 --es START_DISTANCE_TEXT 1.3公里 --ef END_DISTANCE 1100 --es END_DISTANCE_TEXT 1.1公里
  sleep 3
fi

if want exit; then
  say "keep right to the exit"
  guide 66 5 900 34 3400 480 京藏高速 科技路 100 96 --ei ROAD_TYPE 0 --es EXIT_NAME_INFO 12B --es EXIT_DIRECTION_INFO "科技路 软件园" --ei routeRemainTrafficLightNum 2
  lanes 0 0 +33 +18
  sleep 4
  lanes off
fi

if want round; then
  say "roundabout, second of four exits, then a u-turn"
  guide 11 11 260 28 1900 300 科技路 软件园路 60 44 --ei ROUNG_ABOUT_NUM 2 --ei ROUND_ALL_NUM 4 --ei routeRemainTrafficLightNum 1
  sleep 4
  guide 8 8 180 25 700 130 软件园路 软件园路 40 30 --ei routeRemainTrafficLightNum 1
  light 0 1 9
  sleep 5
  light 0 4 0 20
  sleep 3
fi

if want end; then
  say "destination, arrival, navigation ends"
  guide 15 15 120 20 120 20 软件园路 软件园 40 24 --ei TRAFFIC_LIGHT_NUM 0 --ei routeRemainTrafficLightNum 0
  bar 120 1:120
  sleep 4
  state 39; state 9
  lanes off; bar_off
fi

if want odd; then
  say "things that must not break the page: unknown lane, unknown camera, unknown turn, broken json, wrong types"
  state 8
  lanes 71 +56 0
  guide 99 9 300 30 1000 120 学院路 "" 60 40 --ei CAMERA_DIST 200 --ei CAMERA_TYPE 77 --ei CAMERA_INDEX 0
  sleep 2
  b 13012 --es EXTRA_DRIVE_WAY '{"drive_way_enabled":"true","drive_way_size":"1","drive_way_info":"[{\"drive_way_number\":\"1\",\"drive_way_lane_Back_icon\":\"15\"}]"}'
  b 13011 --es EXTRA_TMC_SEGMENT 'not json'
  b 60073 --es lightsData '{' --ei lightsCount 3
  b 10001 --es NEW_ICON 2 --es SEG_REMAIN_DIS 250 --es ROUTE_REMAIN_DIS 900
  sleep 2
  state 9
fi
say done
