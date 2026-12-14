# 시연

`m1-real-sessions.gif`를 뺀 GIF는 모두 임시 홈의 데몬에서 e2e 시나리오로 녹화했다. 실제 Claude 세션이 아니라 심어 둔 업무와 검사 기록, 다시 보낸 훅으로 만든 화면이다. 저장소 루트에서 `./gradlew :server:bootJar`로 jar를 만든 뒤 `web`에서 다시 만든다.

```bash
cd web && GIF_WIDTH=900 GIF_FPS=10 pnpm e2e:gif e2e/phase2-tour.spec.ts e2e/tour.spec.ts e2e/live-office.spec.ts
```

결과는 `web/e2e-results/gifs/`에 생긴다. `phase2-tour.gif`는 이 폴더의 `phase2.gif`로 옮긴다.

## 2판 둘러보기

![2판 둘러보기](phase2.gif)

첫 실행부터 오늘 정리까지를 한 번에 녹화했다: 첫 실행 화면에서 프로젝트 등록 → 홈에 활동이 쌓임 → 새 업무를 한 줄로 만들고 출근 명령 복사 → 질문에 답함 → 판정 카드에서 하나는 반려, 하나는 승인 → 오늘 정리와 방향 점검. 시나리오는 `web/e2e/phase2-tour.spec.ts`.

## 전체 화면 둘러보기

![전체 화면](tour.gif)

같은 데이터로 모든 화면을 차례로 본다: 홈(나에게 온 일에 질문 하나와 판정 대기 하나, 실시간으로 쌓이는 활동) → 세션 → 업무 보드 → 판정 카드(해결, 바뀐 곳, 근거, 판정 네 가지) → 업무 기록 → 라이브 오피스. 시나리오는 `web/e2e/tour.spec.ts`.

## 라이브 오피스

![라이브 오피스](live-office.gif)

백엔드 펭귄(T31), 프런트 고양이(T14), 테스트 시바(T33)가 출근해 "내 차례 · 입력을 기다려요"로 기다리다가, 지시를 받으면 책상에서 일하며 말풍선에 마지막 도구를 띄운다. 프런트 개미가 `ask`로 질문을 남기면 주황색 "!"가 뜨고, 테스트 개미는 퇴근해 휴게실로 걸어간다. 역할별 캐릭터는 저장된 선택을 따른다. 시나리오는 `web/e2e/live-office.spec.ts`.

## M1: 실제 Claude 세션이 화면에 보이는가

![M1 실제 세션](m1-real-sessions.gif)

1차 때 실제 Claude Code 세션 두 개(`ilgaemi/T01`, `ilgaemi/T02` 브랜치)가 보낸 훅으로 세션 화면이 바뀌는 모습이다. 지금 화면과는 모양이 조금 다르다.

- 세션이 업무(T01 인사말 출력 확인, T02 소개글 읽기)와 역할(백엔드, 프런트)과 함께 "일하는 중"에 나타난다.
- 도구를 쓸 때마다 마지막 활동(Bash, Read, Glob)이 새로고침 없이 바뀐다.
- 세션이 끝나면 "오늘 끝남"으로 옮겨 간다.

임시 홈의 데몬에 훅 설치 API로 만든 settings 파일을 `claude --settings`로 넘겨 녹화했다. 실제 `~/.claude/settings.json`은 바꾸지 않았다.
