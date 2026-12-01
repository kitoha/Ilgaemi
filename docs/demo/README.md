# 시연

## M1: 실제 Claude 세션이 화면에 보이는가

![M1 실제 세션](m1-real-sessions.gif)

실제 Claude Code 세션 두 개(`ilgaemi/T01`, `ilgaemi/T02` 브랜치)가 보낸 훅으로 세션 화면이 바뀌는 모습이다.

- 세션이 업무(T01 인사말 출력 확인, T02 소개글 읽기)와 역할(백엔드, 프런트)과 함께 "일하는 중"에 나타난다.
- 도구를 쓸 때마다 마지막 활동(Bash, Read, Glob)이 새로고침 없이 바뀐다.
- 세션이 끝나면 "오늘 끝남"으로 옮겨 간다.

임시 홈의 데몬에 훅 설치 API로 만든 settings 파일을 `claude --settings`로 넘겨 녹화했다. 실제 `~/.claude/settings.json`은 바꾸지 않았다.
