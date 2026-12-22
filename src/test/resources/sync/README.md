# 003 수집 테스트 고정 파일

모든 이름·번호·원문·주소·사진은 가상 값이다. 사진은 JPEG 시작·끝 표식만 있는 작은 바이트의 base64다.

필드 이름과 모양은 2026-12-22 T003 실제 호출 응답을 따랐다(artifact `specs/003-public-alert-sync/contracts/public-sources.md` 1·2절).
실제 응답에서 값만 가상으로 바꿨다.

| 파일 | 내용 |
| --- | --- |
| `disaster-sms-missing.json` | 긴급재난문자: 실종 문자 1건(`DST_SE_NM` `기타`) + 다른 재난문자 1건(`한파`) |
| `disaster-sms-empty.json` | 긴급재난문자: 정상 0건 |
| `safe182-one.json` | 안전Dream: 1건(사진은 본문 안 base64 JPEG) |
| `safe182-empty.json` | 안전Dream: 정상 0건 |
