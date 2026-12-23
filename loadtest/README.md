# 부하 테스트 (JMeter)

운영 서버(ondongne.site)에는 돌리지 않는다. 테스트 전용 DB와 서버를 8090 포트에 따로 띄운다.

JMeter 5.6.3을 내 폴더(`~/apache-jmeter-5.6.3`)에 푼다. 다른 곳이면 `JMETER_HOME`에 경로를 넣는다.

```powershell
.\gradlew.bat bootJar
docker compose -f loadtest/compose.yaml up -d --build
.\loadtest\run.ps1 walk
.\loadtest\run.ps1 browse -Users 50 -Seconds 30
docker compose -f loadtest/compose.yaml down
```

| 시나리오 | 상황 | 볼 것 |
|---|---|---|
| `walk` | 한 사람이 1시간 걷기(위치 5개씩 360번)를 쉬지 않고 보냄 | 위치 저장이 뒤로 갈수록 느려지는지 |
| `browse` | 시민 여러 명이 홈, 상세, 발길 지도를 0.5초 간격으로 엶 | 평균, 95%, 실패 수 |

- 코드를 고친 뒤 다시 잴 때는 `bootJar`와 `up -d --build`를 다시 실행한다.
- 서버를 막 켠 첫 실행은 느리게 나온다. 전후를 비교할 때는 첫 결과를 버리고 두 번째부터 쓴다.
- `walk`는 시험 시민이 두 명뿐이라 `-Walkers`는 2까지만 된다.
- 경보는 시드 TEST 1건이다. 경보가 많을 때의 목록 속도는 이 테스트로 알 수 없다.
- 결과는 `loadtest/results/`에 남고 Git에는 올리지 않는다.
- 화면으로 보려면 `jmeter.bat`을 열고 `loadtest/*.jmx`를 연다.
