# 라이브 오피스 에셋 만들기

원본 큰 그림(`live-office-assets`)을 화면 크기에 맞게 줄여 `public/office/`의 시트 한 장(`office-sheet.png`)과 위치 목록(`office-atlas.json`)으로 묶는다.

```bash
python3 -m venv .venv && .venv/bin/pip install Pillow
.venv/bin/python scripts/office-assets/build.py <원본 폴더>
```

- 원본 폴더는 `tileset/`, `characters/`, `characters-4dir/`가 들어 있는 `live-office-assets`다.
- 바닥은 48px 정사각형이다. 가장자리 테두리를 잘라내고, 나무 바닥은 좌우 이음새를 섞어 이어 붙여도 줄이 보이지 않게 한다. 이어 붙인 모습은 `floor-tiling-check.png`에 남고, 이음새가 남으면 스크립트가 실패한다.
- 벽은 모두 같은 비율로 줄이고, 모서리는 오른쪽 위 하나를 반전해 네 방향을 만든다.
- 캐릭터는 고양이·시바·펭귄만 쓴다. 기본 포즈는 `idle`·`work` 두 가지이고, 걷기와 두리번은 `characters-4dir/`의 4방향 그림(`{역할}_{방향}_{idle|walk_1|walk_2}`)을 쓴다. 키 70px 기준으로 줄이고, 발 밑 가운데를 기준점(`anchor`)으로 둔다.
- 줄일 때 반투명 가장자리를 없애 번지지 않게 한다.
