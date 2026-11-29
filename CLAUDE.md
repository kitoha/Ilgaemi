# 일개미 (ilgaemi)

## 설계 문서

기획·설계 문서는 `vault/설계/`에 있다. `vault/`는 git에서 제외되어 Grep·Glob 검색에 잡히지 않으니, 아래 경로를 Read로 직접 연다.

| 문서 | 읽을 때 |
| --- | --- |
| `vault/설계/기획서.md` | 기능의 목적·범위를 판단할 때, 만들지 않기로 한 것을 확인할 때 |
| `vault/설계/설계.md` | 모듈 경계, 업무 상태 머신, 데이터 모델, 마일스톤을 다룰 때 |
| `vault/설계/server/설계.md` | `server/` 코드를 작성·수정할 때 |
| `vault/설계/web/설계.md` | `web/` 코드를 작성·수정할 때 |
| `vault/설계/design/README.md` | 화면을 만들 때. 시안 이미지는 `vault/설계/design/screens/` |
| `vault/피그마/README.md` | 화면을 만들 때. 피그마 연결 방법, 화면별 링크, 피그마와 `DESIGN.md` 중 무엇을 믿을지 |
| `vault/설계/design/DESIGN.md` | 색·글꼴·간격·컴포넌트 스타일을 정할 때, `web/src/styles/tokens.css`를 고칠 때 (토큰의 원본) |

설계와 다르게 구현해야 하면 구현 전에 사용자에게 알리고, 합의한 내용을 해당 설계 문서에 반영한다.

새 기획·설계·결정 문서도 `vault/설계/` 아래에 만든다. 이 문서들은 로컬 참고용이라 저장소에 커밋하지 않는다.

## Pull Request

PR 본문은 `.github/pull_request_template.md`의 Why / What / Test 형식을 따른다. `vault/`는 저장소에 없으니 본문에 vault 업무 ID(T07 등)나 vault 문서 경로를 쓰지 않는다.
