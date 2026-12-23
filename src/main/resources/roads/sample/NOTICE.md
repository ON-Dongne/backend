# 역삼동 길 표본의 출처와 이용 조건

이 디렉터리의 길 자료는 OpenStreetMap에서 가져와 모양을 바꾼 것이다.

- 출처: © OpenStreetMap contributors, <https://www.openstreetmap.org/copyright>
- 이용 조건: Open Database License(ODbL) 1.0, <https://opendatacommons.org/licenses/odbl/1-0/>. 이 디렉터리의 파일에도 같은 조건이 적용된다.
- 받은 날: 2026-12-23
- 받은 곳과 조건: Overpass API에서 JSON으로 받았다.

```text
way(around:750,37.5006,127.0364)["highway"];out body geom;
```

- 바꾼 방법: `tools/roads/build_roads.py`. 걸을 수 없는 길을 빼고, 갈림길에서 자른 뒤 20m 이하로 나누고, 나란히 겹친 길을 하나로 묶었다.

```text
python tools/roads/build_roads.py <받은 JSON> <빈 디렉터리> --bbox 127.0305,37.4959,127.0423,37.5053 --version 20261223-1
```

OpenStreetMap은 계속 바뀌므로 다시 받으면 결과가 조금 다를 수 있다. 다시 만들면 `roadVersion`과 받은 날을 함께 고친다.
