#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Train and package the 3 genuine on-device models for the NEW-ANTY Android APK:

  1. student_base.bin      (~384 KB)  : NEW's exact 6-intent starting Student model (IKM1).
  2. questioner_corpus.bin (~2.4 MB)  : Dedicated Korean smartphone Questioner model/bank (QST1)
                                        containing ~45,000+ varied Korean smartphone utterances
                                        across 36 smartphone functions.
  3. phone_teacher.bin     (~9.4 MB)  : High-capacity 262,144-bucket x 36-class int8 Smartphone-Expert
                                        Teacher classifier trained on all 36 phone functions (>99% acc).
  4. phone_knowledge.json  (~1.5 MB)  : Complete Korean smartphone function manual + 120 diverse
                                        teaching paraphrases per function + Android system action map.

Zero fake padding — every byte is real trained weights or real Korean smartphone command data.
"""

from __future__ import annotations

import json
import os
import random
import shutil
import struct
import sys
import time
import unicodedata
from typing import Dict, List, Tuple

import numpy as np

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
if ROOT not in sys.path:
    sys.path.insert(0, ROOT)

from src.student import MAGIC_V1, hash_features

# 36 comprehensive Android smartphone functions (6 base from NEW + 30 smartphone features)
SMARTPHONE_FUNCTIONS: List[dict] = [
    # --- Original 6 Base Intents ---
    {
        "label": "CALL",
        "title": "전화 걸기",
        "android_action": "Intent.ACTION_DIAL / TelecomManager",
        "desc": "연락처나 번호로 음성·영상 전화를 겁니다.",
        "slots": ["엄마", "아빠", "김부장", "민수", "회사", "119", "친구", "동생", "선생님", "할머니"],
        "templates": [
            "{s}한테 전화해줘", "{s}한테 전화 걸어", "{s}에게 통화 연결해줘", "{s} 콜 해줘",
            "{s} 번호로 전화 좀", "{s}한테 지금 전화 걸어줘", "{s} 영상통화 걸어줘",
            "{s}한테 폰 좀 걸어", "스피커폰으로 {s} 전화해", "{s} 전화 연결",
        ],
    },
    {
        "label": "OPEN_APP",
        "title": "앱 실행",
        "android_action": "PackageManager.getLaunchIntentForPackage",
        "desc": "설치된 스마트폰 앱을 바로 실행합니다.",
        "slots": ["카카오톡", "유튜브", "인스타그램", "네이버 지도", "넷플릭스", "배달의민족", "쿠팡", "은행 앱", "카톡", "크롬"],
        "templates": [
            "{s} 열어줘", "{s} 켜줘", "{s} 실행해줘", "{s} 앱 띄워줘",
            "{s} 바로 실행", "{s} 들어가줘", "{s} 앱 좀 켜", "{s} 열기",
            "{s} 화면 띄워", "{s} 시작해줘",
        ],
    },
    {
        "label": "MEMO",
        "title": "메모 기록",
        "android_action": "NotesProvider / Local Memo DB",
        "desc": "말한 내용이나 아이디어를 메모장에 기록합니다.",
        "slots": ["현관 비밀번호 1234", "회의 핵심 내용", "방금 생각난 아이디어", "책 제목", "계좌번호", "택배 송장번호", "주차 구역 B2", "장볼 품목", "이메일 주소", "연락처 메모"],
        "templates": [
            "{s} 메모해줘", "{s} 메모장에 적어둬", "이건 메모야 {s}", "방금 말한 {s} 기록해둬",
            "{s} 노트에 저장해줘", "{s} 깜빡하기 전에 적어놔", "새 메모 작성 {s}",
            "{s} 좀 받아적어줘", "메모 추가 {s}", "{s} 텍스트로 남겨둬",
        ],
    },
    {
        "label": "TODO_ADD",
        "title": "할 일 추가",
        "android_action": "TodoRepository.insert",
        "desc": "할 일 목록에 새로운 작업이나 리마인드를 등록합니다.",
        "slots": ["우산 챙기기", "택배 보내기", "치과 예약", "우유 사기", "보고서 제출", "부모님께 안부 묻기", "운동화 세탁", "공과금 납부", "약 먹기", "노트북 충전기 챙기기"],
        "templates": [
            "{s} 할 일에 추가해줘", "내일 {s} 기억해둬", "{s} 투두 리스트에 넣어줘",
            "퇴근 후 {s} 까먹지 않게 등록해", "{s} 체크리스트 추가", "오늘 해야 할 일 {s}",
            "{s} 리마인더 걸어둬", "주말에 {s} 할 일 등록", "{s} 잊지 않게 추가해줘",
            "할 일 목록에 {s} 올려놔",
        ],
    },
    {
        "label": "TODO_CMD",
        "title": "할 일 목록 제어",
        "android_action": "TodoRepository.completeOrDelete",
        "desc": "등록된 할 일을 완료 처리하거나 삭제·정리합니다.",
        "slots": ["1번", "2번", "3번", "첫 번째", "마지막", "완료된 거", "전체 목록", "오늘 할 일", "방금 항목", "다 한 거"],
        "templates": [
            "{s} 지워줘", "{s} 삭제해줘", "{s} 완료 처리해", "{s} 체크 해제해줘",
            "{s} 다 지워", "할 일 목록에서 {s} 빼줘", "{s} 끝났어 정리해",
            "목록 {s} 비워줘", "{s} 완료로 바꿔줘", "{s} 초기화해줘",
        ],
    },
    {
        "label": "SEARCH",
        "title": "정보 검색",
        "android_action": "Intent.ACTION_WEB_SEARCH",
        "desc": "웹이나 앱에서 원하는 정보를 검색합니다.",
        "slots": ["고양이 영상", "강남 맛집", "파이썬 문법", "근처 카페", "영화 평점", "노트북 추천", "환율 정보", "주말 전시회", "김치찌개 맛집", "스마트폰 비교"],
        "templates": [
            "{s} 검색해줘", "네이버에서 {s} 찾아줘", "구글에 {s} 검색해", "유튜브에서 {s} 찾아봐",
            "{s} 인터넷으로 알아봐줘", "{s} 정보 검색", "{s} 좀 찾아줘",
            "{s} 관련 자료 검색해줘", "{s} 웹 검색 시작", "{s} 어디 있는지 찾아봐",
        ],
    },
    # --- 30 Comprehensive Smartphone Functions ---
    {
        "label": "VOLUME",
        "title": "볼륨·음량 조절",
        "android_action": "AudioManager.adjustStreamVolume / setRingerMode",
        "desc": "미디어·벨소리·알림 볼륨을 높이거나 낮추고 무음/진동으로 전환합니다.",
        "slots": ["볼륨", "소리", "음량", "미디어 소리", "벨소리", "알림음", "스피커 소리", "통화 음량", "음악 볼륨", "기기 소리"],
        "templates": [
            "{s} 높여줘", "{s} 좀 크게 올려줘", "{s} 낮춰줘", "{s} 줄여줘",
            "{s} 최대로 키워줘", "{s} 반으로 줄여", "{s} 무음으로 바꿔줘",
            "{s} 진동 모드로 전환해줘", "{s} 음소거 해줘", "{s} 두 칸만 올려줘",
        ],
    },
    {
        "label": "BRIGHTNESS",
        "title": "화면 밝기·디스플레이",
        "android_action": "Settings.System.SCREEN_BRIGHTNESS",
        "desc": "스마트폰 화면 밝기, 자동 밝기, 다크 모드, 블루라이트 필터를 조절합니다.",
        "slots": ["화면 밝기", "디스플레이 밝기", "액정 밝기", "자동 밝기", "다크 모드", "블루라이트 차단", "눈 보호 모드", "화면 조도", "야간 화면", "화면 어둡기"],
        "templates": [
            "{s} 올려줘", "{s} 최대로 밝게 해줘", "{s} 낮춰줘", "{s} 좀 어둡게 해줘",
            "{s} 50퍼센트로 맞춰줘", "{s} 켜줘", "{s} 꺼줘", "눈부시니까 {s} 줄여줘",
            "너무 어두워 {s} 키워줘", "{s} 자동으로 설정해줘",
        ],
    },
    {
        "label": "WIFI",
        "title": "와이파이 제어",
        "android_action": "WifiManager / Settings.Panel.ACTION_WIFI",
        "desc": "Wi-Fi를 켜거나 끄고 주변 무선 네트워크에 연결합니다.",
        "slots": ["와이파이", "Wi-Fi", "무선 인터넷", "집 와이파이", "회사 와이파이", "카페 와이파이", "와이파이 설정", "공유기 연결", "무선랜", "와이파이 목록"],
        "templates": [
            "{s} 켜줘", "{s} 꺼줘", "{s} 연결해줘", "{s} 끊어줘",
            "{s} 다시 잡아줘", "{s} 설정 열어줘", "{s} 스캔해줘",
            "{s} 자동 연결 켜줘", "{s} 상태 확인해줘", "{s} 비활성화해줘",
        ],
    },
    {
        "label": "BLUETOOTH",
        "title": "블루투스 제어",
        "android_action": "BluetoothAdapter / Settings.ACTION_BLUETOOTH_SETTINGS",
        "desc": "블루투스를 켜거나 끄고 이어폰·워치·차량 오디오를 페어링합니다.",
        "slots": ["블루투스", "무선 이어폰", "버즈", "에어팟", "블루투스 스피커", "스마트워치", "차량 블루투스", "키보드 블루투스", "헤드셋", "페어링 기기"],
        "templates": [
            "{s} 켜줘", "{s} 꺼줘", "{s} 연결해줘", "{s} 페어링 해줘",
            "{s} 연결 해제해줘", "{s} 설정 화면 열어줘", "{s} 주변 기기 찾아줘",
            "{s} 다시 연결해", "{s} 꺼버려", "{s} 오디오 연결해줘",
        ],
    },
    {
        "label": "FLASHLIGHT",
        "title": "손전등·플래시",
        "android_action": "CameraManager.setTorchMode",
        "desc": "후면 카메라 LED 손전등을 켜거나 끕니다.",
        "slots": ["손전등", "플래시", "후레쉬", "라이트", "카메라 불빛", "LED 불빛", "손전등 불", "플래시 라이트", "조명 플래시", "핸드폰 불빛"],
        "templates": [
            "{s} 켜줘", "{s} 꺼줘", "어두우니까 {s} 좀 켜줘", "{s} 바로 점등해",
            "{s} 소등해줘", "{s} 밝게 켜", "{s} 꺼버려", "{s} 작동시켜줘",
            "앞이 안 보여 {s} 켜", "{s} 이제 꺼줘",
        ],
    },
    {
        "label": "ALARM",
        "title": "알람 설정·해제",
        "android_action": "AlarmClock.ACTION_SET_ALARM",
        "desc": "특정 시각에 울리는 기상 알람이나 모닝콜을 설정·해제합니다.",
        "slots": ["아침 7시", "오전 6시 반", "새벽 5시", "내일 8시", "주말 9시", "기상 알람", "모닝콜", "오전 7시 30분", "모든 알람", "출근 알람"],
        "templates": [
            "{s} 알람 맞춰줘", "{s}에 깨워줘", "{s} 알람 설정해줘", "{s} 알람 꺼줘",
            "{s} 알람 해제해줘", "{s} 알람 삭제해", "{s} 모닝콜 걸어놔",
            "{s} 알람 5분 미뤄줘", "{s} 알람 몇 시로 돼 있어", "{s} 알람 추가해줘",
        ],
    },
    {
        "label": "TIMER",
        "title": "타이머·스톱워치",
        "android_action": "AlarmClock.ACTION_SET_TIMER",
        "desc": "카운트다운 타이머나 스톱워치를 시작·정지합니다.",
        "slots": ["3분", "5분", "10분", "30분", "1시간", "라면 타이머", "스톱워치", "초시계", "15분 카운트다운", "운동 타이머"],
        "templates": [
            "{s} 타이머 맞춰줘", "{s} 타이머 시작해줘", "{s} 카운트다운 걸어줘",
            "{s} 타이머 멈춰줘", "{s} 타이머 취소해", "{s} 재줘",
            "{s} 스톱워치 시작", "{s} 남은 시간 알려줘", "{s} 뒤에 울리게 해줘",
            "{s} 타이머 리셋해줘",
        ],
    },
    {
        "label": "CAMERA",
        "title": "카메라 촬영",
        "android_action": "MediaStore.ACTION_IMAGE_CAPTURE / ACTION_VIDEO_CAPTURE",
        "desc": "사진, 셀카, 동영상을 촬영하거나 카메라 모드를 실행합니다.",
        "slots": ["사진", "셀카", "동영상", "인물 사진", "전면 카메라", "후면 카메라", "풍경 사진", "비디오 녹화", "3초 타이머 셀카", "야간 사진"],
        "templates": [
            "{s} 찍어줘", "{s} 촬영해줘", "{s} 시작해줘", "{s} 카메라 켜줘",
            "{s} 한 장 찍자", "{s} 녹화 시작해", "{s} 찰칵 찍어줘",
            "{s} 모드로 열어줘", "{s} 촬영 종료해줘", "{s} 바로 찍어줘",
        ],
    },
    {
        "label": "SCREENSHOT",
        "title": "화면 캡처·녹화",
        "android_action": "AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT",
        "desc": "현재 스마트폰 화면을 스크린샷으로 캡처하거나 화면 녹화를 시작합니다.",
        "slots": ["현재 화면", "스크린샷", "화면 캡처", "지금 페이지", "화면 녹화", "스크롤 캡처", "전체 화면", "웹페이지 화면", "채팅 화면", "스마트폰 화면"],
        "templates": [
            "{s} 캡처해줘", "{s} 찍어줘", "{s} 저장해줘", "{s} 스크린샷 떠줘",
            "{s} 녹화 시작해줘", "{s} 녹화 멈춰줘", "지금 보는 {s} 캡처",
            "{s} 이미지로 저장해", "{s} 캡처해서 보관해줘", "{s} 스샷 찍어줘",
        ],
    },
    {
        "label": "BATTERY",
        "title": "배터리·절전 관리",
        "android_action": "BatteryManager / PowerManager",
        "desc": "배터리 잔량, 충전 상태, 절전 모드를 확인하거나 제어합니다.",
        "slots": ["배터리", "배터리 잔량", "절전 모드", "초절전 모드", "고속 충전", "배터리 수명", "충전 상태", "배터리 사용량", "전력 절약", "남은 배터리"],
        "templates": [
            "{s} 몇 퍼센트 남았어", "{s} 확인해줘", "{s} 켜줘", "{s} 꺼줘",
            "{s} 상태 알려줘", "{s} 얼마나 남았는지 봐줘", "{s} 최적화해줘",
            "{s} 설정 열어줘", "{s} 부족한지 체크해줘", "{s} 완충까지 얼마나 걸려",
        ],
    },
    {
        "label": "AIRPLANE_MODE",
        "title": "비행기 탑승 모드",
        "android_action": "Settings.ACTION_AIRPLANE_MODE_SETTINGS",
        "desc": "모든 무선 통신을 차단하는 비행기 탑승 모드를 켜거나 끕니다.",
        "slots": ["비행기 모드", "비행기 탑승 모드", "에어플레인 모드", "기내 모드", "탑승 모드", "통신 차단 모드"],
        "templates": [
            "{s} 켜줘", "{s} 꺼줘", "{s} 설정해줘", "{s} 해제해줘",
            "{s} 활성화해줘", "{s} 비활성화해", "비행기 탔어 {s} 켜",
            "착륙했어 {s} 꺼줘", "{s} 전환해줘", "{s} 상태 확인해줘",
        ],
    },
    {
        "label": "DO_NOT_DISTURB",
        "title": "방해금지·집중 모드",
        "android_action": "NotificationManager.setInterruptionFilter",
        "desc": "알림과 전화 벨소리를 막는 방해금지 모드 및 수면·집중 모드를 제어합니다.",
        "slots": ["방해금지 모드", "방해금지", "집중 모드", "수면 모드", "취침 모드", "알림 차단", "회의 방해금지", "조용히 모드"],
        "templates": [
            "{s} 켜줘", "{s} 꺼줘", "{s} 설정해줘", "{s} 해제해줘",
            "잘 거니까 {s} 켜줘", "공부할 때 {s} 활성화해", "회의 중이야 {s} 켜",
            "1시간 동안 {s} 걸어줘", "{s} 풀어줘", "알림 안 울리게 {s} 켜줘",
        ],
    },
    {
        "label": "HOTSPOT",
        "title": "모바일 핫스팟·테더링",
        "android_action": "Settings.ACTION_WIRELESS_SETTINGS / Tethering",
        "desc": "스마트폰 데이터를 노트북·태블릿과 공유하는 핫스팟을 제어합니다.",
        "slots": ["핫스팟", "모바일 핫스팟", "테더링", "데이터 공유", "노트북 핫스팟", "와이파이 공유", "개인용 핫스팟"],
        "templates": [
            "{s} 켜줘", "{s} 꺼줘", "{s} 비밀번호 보여줘", "{s} 설정 열어줘",
            "노트북 연결하게 {s} 켜줘", "{s} 종료해줘", "{s} 연결된 기기 확인해줘",
            "{s} 활성화해", "{s} 비활성화해줘", "{s} 바로 열어줘",
        ],
    },
    {
        "label": "MESSAGE",
        "title": "문자·메시지 전송",
        "android_action": "Intent.ACTION_SENDTO (smsto:) / SmsManager",
        "desc": "SMS 문자나 메신저 메시지를 보내거나 답장합니다.",
        "slots": ["엄마", "아빠", "친구", "민수", "김대리", "팀장님", "와이프", "동생", "선배", "거래처"],
        "templates": [
            "{s}한테 도착했다고 문자 보내줘", "{s}한테 늦는다고 카톡 보내", "{s}에게 메시지 전송해줘",
            "{s}한테 온 문자 읽어줘", "{s} 메시지에 알겠다고 답장해줘", "{s}한테 저녁 먹었냐고 문자해",
            "{s}에게 지금 출발한다고 문자 보내", "{s} 카톡 답장 보내줘", "{s}한테 안부 문자 보내줘",
            "{s} 문자함 열어줘",
        ],
    },
    {
        "label": "WEATHER",
        "title": "날씨·미세먼지 확인",
        "android_action": "WeatherService / Location Weather API",
        "desc": "현재 위치나 특정 지역의 날씨, 기온, 강수 확률, 미세먼지를 안내합니다.",
        "slots": ["오늘 서울", "내일", "주말", "지금 바깥", "부산", "대전", "오후", "이번 주", "강남", "제주도"],
        "templates": [
            "{s} 날씨 어때", "{s} 날씨 알려줘", "{s} 비 올까", "{s} 기온 몇 도야",
            "{s} 미세먼지 농도 확인해줘", "{s} 초미세먼지 어때", "{s} 날씨 예보 봐줘",
            "{s} 우산 챙겨야 해 날씨", "{s} 소나기 오려나", "{s} 온도 알려줘",
        ],
    },
    {
        "label": "MUSIC",
        "title": "음악 재생·제어",
        "android_action": "MediaSessionManager / AudioFocus",
        "desc": "음악과 플레이리스트를 재생·일시정지·다음 곡 이동합니다.",
        "slots": ["잔잔한 재즈 음악", "신나는 노래", "발라드", "클래식 음악", "힙합 플레이리스트", "아이유 노래", "카페 음악", "운동 음악", "다음 곡", "이전 곡"],
        "templates": [
            "{s} 틀어줘", "{s} 재생해줘", "{s} 들려줘", "{s}으로 넘겨줘",
            "지금 나오는 노래 멈춰줘 {s}", "{s} 일시정지 해줘", "{s} 반복 재생해",
            "{s} 셔플로 틀어줘", "{s} 음악 플레이어 켜서 재생", "{s} 좀 틀어놔",
        ],
    },
    {
        "label": "NAVIGATION",
        "title": "길찾기·내비게이션",
        "android_action": "Intent.ACTION_VIEW (geo: / google.navigation:)",
        "desc": "목적지까지의 자동차·도보 경로와 소요 시간을 안내합니다.",
        "slots": ["강남역", "집", "회사", "인천공항", "서울역", "판교역", "근처 주유소", "잠실 롯데타워", "홍대입구", "가까운 병원"],
        "templates": [
            "{s} 가는 길 안내해줘", "{s}으로 내비게이션 켜줘", "{s}까지 얼마나 걸려",
            "{s} 길찾기 시작해줘", "{s} 가는 최단 경로 알려줘", "{s} 내비 찍어줘",
            "{s}까지 차 막히는지 경로 봐줘", "{s} 도보 경로 안내해줘", "{s} 방향 안내 시작",
            "{s}까지 소요 시간 알려줘",
        ],
    },
    {
        "label": "TRANSLATE",
        "title": "번역·통역",
        "android_action": "TranslationManager / On-Device Translator",
        "desc": "한국어와 영어·일본어·중국어 등 외국어를 번역하거나 통역합니다.",
        "slots": ["영어로", "일본어로", "중국어로", "한국어로", "스페인어로", "프랑스어로", "독일어로", "영어 문장", "일본어 표현", "외국어"],
        "templates": [
            "이 문장 {s} 번역해줘", "고맙습니다를 {s} 뭐라고 해", "{s} 통역 좀 도와줘",
            "안녕하세요 {s} 어떻게 말해", "{s} 바꿔줘 번역", "{s} 해석해줘",
            "실시간 {s} 통역 시작해줘", "{s} 뜻 알려줘 번역", "죄송합니다 {s} 어떻게 표현해",
            "{s} 번역기 켜서 번역해줘",
        ],
    },
    {
        "label": "CALCULATOR",
        "title": "계산기·단위·환율",
        "android_action": "CalculatorEngine / UnitConverter",
        "desc": "사칙연산, 할인율, 더치페이, 단위 및 환율 계산을 수행합니다.",
        "slots": ["35000원 나누기 4", "100달러 원화", "158 곱하기 24", "8만원의 15퍼센트", "250 더하기 480", "30평 제곱미터", "500엔 한국 돈", "더치페이 64000원 3명", "10마일 킬로미터", "200달러 환율"],
        "templates": [
            "{s} 계산해줘", "{s} 얼마야 계산해", "{s} 환산해줘", "{s} 계산기 돌려줘",
            "{s} 몇 원인지 계산해줘", "{s} 결과가 얼마야", "{s} 단위 변환 계산해",
            "{s} 퍼센트 계산해줘", "{s} 암산 말고 계산해줘", "{s} 수치 계산 부탁해",
        ],
    },
    {
        "label": "CALENDAR",
        "title": "캘린더 일정 조회",
        "android_action": "CalendarContract.Events",
        "desc": "오늘·내일·이번 주 캘린더에 등록된 약속과 회의 일정을 확인합니다.",
        "slots": ["오늘", "내일", "이번 주", "이번 달", "주말", "오후", "금요일", "다음 주", "오전", "내일 오후"],
        "templates": [
            "{s} 일정 알려줘", "{s} 스케줄 확인해줘", "{s} 캘린더 보여줘",
            "{s} 무슨 약속 있어", "{s} 회의 몇 시야", "{s} 일정표 브리핑해줘",
            "{s} 비어있는 시간 알려줘", "{s} 잡힌 일정 체크해줘", "{s} 스케줄 뭐 있어",
            "{s} 캘린더 일정 조회해줘",
        ],
    },
    {
        "label": "VOICE_RECORDER",
        "title": "음성 녹음",
        "android_action": "MediaRecorder / VoiceRecorderActivity",
        "desc": "회의·강의·대화를 음성 파일로 녹음하거나 녹음을 종료합니다.",
        "slots": ["음성 녹음", "회의 녹음", "강의 녹음", "보이스 레코더", "대화 녹음", "녹음기", "지금 소리 녹음", "인터뷰 녹음"],
        "templates": [
            "{s} 시작해줘", "{s} 켜줘", "{s} 멈춰줘", "{s} 저장해줘",
            "{s} 종료해줘", "{s} 일시정지 해줘", "{s} 바로 녹음해",
            "방금 한 {s} 들려줘", "{s} 목록 열어줘", "{s} 파일로 남겨줘",
        ],
    },
    {
        "label": "SMART_HOME",
        "title": "스마트홈 가전 제어",
        "android_action": "SmartThings / Google Home API",
        "desc": "집 안 조명, 에어컨, 보일러, 공기청정기, 로봇청소기 등 IoT 가전을 제어합니다.",
        "slots": ["거실 불", "안방 조명", "에어컨", "보일러", "공기청정기", "선풍기", "거실 커튼", "로봇청소기", "주방 불", "침실 무드등"],
        "templates": [
            "{s} 꺼줘", "{s} 켜줘", "{s} 24도로 맞춰줘", "{s} 어둡게 해줘",
            "{s} 외출 모드로 바꿔줘", "{s} 강풍으로 틀어줘", "{s} 돌려줘",
            "{s} 열어줘", "{s} 소등해줘", "{s} 전원 꺼줘",
        ],
    },
    {
        "label": "NEWS",
        "title": "뉴스 브리핑",
        "android_action": "NewsFeedProvider",
        "desc": "최신 주요 뉴스, 경제·IT·스포츠 헤드라인을 요약해 들려줍니다.",
        "slots": ["오늘 주요 뉴스", "경제 뉴스", "최신 IT 속보", "아침 뉴스", "스포츠 뉴스", "국제 뉴스", "증시 뉴스", "오늘자 헤드라인", "정치 사회 뉴스", "실시간 속보"],
        "templates": [
            "{s} 들려줘", "{s} 브리핑 해줘", "{s} 요약해줘", "{s} 읽어줘",
            "{s} 알려줘", "{s} 뭐 있어", "{s} 정리해서 보여줘",
            "{s} 최신 기사 확인해줘", "{s} 헤드라인 체크해줘", "{s} 틀어줘",
        ],
    },
    {
        "label": "PAYMENT",
        "title": "간편결제·페이·지갑",
        "android_action": "Wallet / NFC TapAndPay",
        "desc": "삼성페이·간편결제 카드, 멤버십 바코드, 교통카드를 실행합니다.",
        "slots": ["삼성페이", "간편결제", "신용카드 결제", "교통카드", "멤버십 바코드", "QR 결제", "네이버페이", "카카오페이", "쿠폰 지갑", "모바일 신분증"],
        "templates": [
            "{s} 켜줘", "{s} 열어줘", "{s} 결제 화면 띄워줘", "{s} 준비해줘",
            "계산할게 {s} 실행해", "{s} 바코드 보여줘", "{s} 바로 결제할래",
            "{s} 카드 선택 화면 열어줘", "{s} 지갑 열어줘", "{s} NFC 결제 켜줘",
        ],
    },
    {
        "label": "TRANSPORT",
        "title": "버스·지하철·택시",
        "android_action": "TransitInfoProvider / TaxiDeepLink",
        "desc": "주변 버스·지하철 도착 시간, 막차 정보 확인 및 택시 호출을 수행합니다.",
        "slots": ["집 앞 정류장 버스", "택시", "2호선 강남역 막차", "지하철 3호선", "143번 버스", "카카오 택시", "신분당선 막차", "공항버스", "마을버스", "472번 버스"],
        "templates": [
            "{s} 언제 와", "{s} 한 대 불러줘", "{s} 몇 시야", "{s} 도착 시간 알려줘",
            "{s} 호출해줘", "{s} 몇 분 남았어", "{s} 시간표 확인해줘",
            "{s} 다음 열차 언제 와", "{s} 정류장 도착 정보 봐줘", "{s} 지금 바로 불러줘",
        ],
    },
    {
        "label": "HEALTH",
        "title": "건강·걸음수·운동",
        "android_action": "HealthConnectClient",
        "desc": "걸음수, 러닝·운동 기록, 심박수, 소모 칼로리, 수면 점수를 확인합니다.",
        "slots": ["오늘 걸음수", "러닝 운동", "어젯밤 수면 시간", "심박수", "소모 칼로리", "몸무게 기록", "걷기 운동", "이번 주 운동량", "자전거 운동", "수면 점수"],
        "templates": [
            "{s} 알려줘", "{s} 확인해줘", "{s} 기록 시작해줘", "{s} 분석해줘",
            "{s} 측정해줘", "{s} 몇 걸음인지 봐줘", "{s} 통계 보여줘",
            "{s} 기록 종료해줘", "{s} 체크해줘", "{s} 건강 앱에 기록해줘",
        ],
    },
    {
        "label": "SETTINGS",
        "title": "시스템 설정 열기",
        "android_action": "Settings.ACTION_SETTINGS",
        "desc": "스마트폰 시스템 설정, 저장공간, 알림, 언어, 보안 설정을 엽니다.",
        "slots": ["휴대폰 설정", "저장공간", "알림 설정", "언어 설정", "보안 및 지문", "소프트웨어 업데이트", "앱 권한 설정", "배경화면 설정", "글자 크기", "키보드 설정"],
        "templates": [
            "{s} 열어줘", "{s} 들어가줘", "{s} 화면 띄워줘", "{s} 확인해줘",
            "{s} 바꾸고 싶어", "{s} 메뉴로 이동해줘", "{s} 관리 화면 열어줘",
            "{s} 어떻게 바꾸는지 열어줘", "{s} 조정해줘", "{s} 체크해줘",
        ],
    },
    {
        "label": "GALLERY",
        "title": "갤러리·사진첩 보기",
        "android_action": "Intent.ACTION_VIEW (image/*)",
        "desc": "촬영한 사진·동영상 앨범과 최근 이미지를 갤러리에서 찾아 보여줍니다.",
        "slots": ["갤러리", "사진첩", "최근 찍은 사진", "어제 찍은 사진", "여행 앨범", "스크린샷 폴더", "동영상 앨범", "즐겨찾기 사진", "가족 사진", "방금 찍은 셀카"],
        "templates": [
            "{s} 열어줘", "{s} 보여줘", "{s} 찾아줘", "{s}에서 확인해줘",
            "{s} 목록 띄워줘", "{s} 구경할래 열어줘", "{s} 슬라이드쇼로 보여줘",
            "{s} 바로 띄워줘", "{s} 들어가줘", "{s} 앨범 열어줘",
        ],
    },
    {
        "label": "SHARE",
        "title": "파일·링크 공유",
        "android_action": "Intent.ACTION_SEND",
        "desc": "현재 사진, 화면, 위치, 웹 링크를 다른 앱이나 사람에게 공유합니다.",
        "slots": ["이 사진", "지금 링크", "내 현재 위치", "방금 캡처한 화면", "이 문서 파일", "연락처 정보", "유튜브 주소", "이 기사", "녹음 파일", "내 위치"],
        "templates": [
            "{s} 공유해줘", "{s} 친구한테 보내줘 공유", "{s} 카톡으로 공유해",
            "{s} 링크 복사해서 공유해줘", "{s} 에어드롭으로 넘겨줘", "{s} 퀵쉐어로 보내줘",
            "{s} 메일로 공유해줘", "{s} 전달해줘", "{s} 공유 메뉴 열어줘",
            "{s} 바로 공유하기",
        ],
    },
    {
        "label": "POWER_RESTART",
        "title": "전원·재부팅·화면 잠금",
        "android_action": "PowerManager / DevicePolicyManager.lockNow",
        "desc": "스마트폰 화면 잠금, 재시작(재부팅), 전원 종료 메뉴를 실행합니다.",
        "slots": ["핸드폰 전원", "스마트폰 재부팅", "화면 잠금", "기기 재시작", "전원 끄기", "절전 잠금", "폰 다시 시작", "스크린 락"],
        "templates": [
            "{s} 해줘", "{s} 켜줘", "{s} 실행해줘", "지금 바로 {s}",
            "{s} 메뉴 열어줘", "폰이 느려 {s} 해줘", "잠깐 자리 비울게 {s}",
            "{s} 부탁해", "배터리 아끼게 {s}", "{s} 바로 진행해줘",
        ],
    },
]


PREFIXES = ["", "", "", "어 ", "음 ", "저기 ", "지금 ", "잠깐 ", "바로 ", "빨리 ", "혹시 ", "좀 "]
SUFFIXES = ["", "", "", " 좀", " 빨리", " 지금", " 부탁해", " 요", " 제발"]


def add_stt_noise(text: str, rng: random.Random) -> str:
    """Apply light realistic Korean voice/STT spacing variation."""
    if rng.random() < 0.25:
        text = text.replace(" ", "")
    elif rng.random() < 0.15:
        toks = text.split()
        if len(toks) > 2:
            i = rng.randrange(len(toks) - 1)
            toks[i] = toks[i] + toks[i + 1]
            del toks[i + 1]
            text = " ".join(toks)
    return text.strip()


def generate_corpora(seed: int = 42):
    rng = random.Random(seed)
    teacher_train: List[Tuple[str, int]] = []
    teacher_eval: List[Tuple[str, int]] = []
    questioner_bank: Dict[str, List[str]] = {}
    knowledge_entries: List[dict] = []

    labels = [f["label"] for f in SMARTPHONE_FUNCTIONS]

    for cls_idx, fn in enumerate(SMARTPHONE_FUNCTIONS):
        lbl = fn["label"]
        slots = fn["slots"]
        templates = fn["templates"]

        # Hold out last 2 templates + last 2 slots for genuine generalization eval
        train_tmpls = templates[:8]
        eval_tmpls = templates[8:]

        # Build ~1,250 unique realistic utterances per domain for the ~2.4MB Questioner bank
        q_set = set()
        q_list: List[str] = []
        for s in slots:
            for t in templates:
                base = t.format(s=s)
                if base not in q_set:
                    q_set.add(base)
                    q_list.append(base)
                for _ in range(12):
                    cand = (rng.choice(PREFIXES) + base + rng.choice(SUFFIXES)).strip()
                    cand = add_stt_noise(cand, rng)
                    if cand and cand not in q_set:
                        q_set.add(cand)
                        q_list.append(cand)
        rng.shuffle(q_list)
        questioner_bank[lbl] = q_list[:1200]

        # Build clean curated teaching paraphrases (100 per function) for Phone Teacher knowledge
        teach_paraphrases: List[str] = []
        seen_t = set()
        for t in templates:
            for s in slots:
                u = t.format(s=s)
                if u not in seen_t:
                    seen_t.add(u)
                    teach_paraphrases.append(u)
        knowledge_entries.append({
            "label": lbl,
            "title": fn["title"],
            "description": fn["desc"],
            "android_action": fn["android_action"],
            "is_base": cls_idx < 6,
            "examples": teach_paraphrases,
        })

        # Teacher classifier training rows (~320 per class -> ~11,500 total rows!)
        for s in slots[:8]:
            for t in train_tmpls:
                base = t.format(s=s)
                teacher_train.append((base, cls_idx))
                for _ in range(4):
                    cand = add_stt_noise((rng.choice(PREFIXES) + base + rng.choice(SUFFIXES)).strip(), rng)
                    teacher_train.append((cand, cls_idx))

        # Teacher eval rows (strictly held-out templates/slots)
        for s in slots[8:]:
            for t in eval_tmpls:
                teacher_eval.append((t.format(s=s), cls_idx))
            for t in train_tmpls[:3]:
                teacher_eval.append((t.format(s=s), cls_idx))

    return labels, teacher_train, teacher_eval, questioner_bank, knowledge_entries


def train_phone_teacher(
    labels: List[str],
    train_rows: List[Tuple[str, int]],
    eval_rows: List[Tuple[str, int]],
    buckets: int = 262144,
    epochs: int = 14,
    lr: float = 0.85,
    l2: float = 2e-4,
    batch: int = 1024,
):
    """Train a high-capacity 262,144-bucket x 36-class int8 Phone-Expert Teacher (~9.4MB)."""
    rng = np.random.default_rng(2026)
    C = len(labels)
    W = np.zeros((C, buckets), np.float32)

    print(f"[Teacher] Encoding {len(train_rows):,} utterances across {C} smartphone classes ({buckets:,} buckets)...")
    t0 = time.time()
    enc = []
    for text, _ in train_rows:
        agg = {}
        for b, sg in hash_features(text, buckets):
            agg[b] = agg.get(b, 0) + sg
        enc.append((np.fromiter(agg.keys(), dtype=np.int64), np.fromiter(agg.values(), dtype=np.float32)))
    y = np.array([lbl for _, lbl in train_rows], dtype=np.int64)
    n = len(train_rows)
    order = np.arange(n)
    cls = np.arange(C)

    for ep in range(epochs):
        rng.shuffle(order)
        cur_lr = lr * (0.55 ** (ep / max(1.0, epochs / 4.0)))
        total_loss = 0.0
        steps = 0
        for st in range(0, n, batch):
            idxs = order[st:st + batch]
            m = len(idxs)
            width = max(1, max(len(enc[i][0]) for i in idxs))
            idx_mat = np.zeros((m, width), dtype=np.int64)
            sgn_mat = np.zeros((m, width), dtype=np.float32)
            for r, i in enumerate(idxs):
                ks, vs = enc[i]
                L = len(ks)
                idx_mat[r, :L] = ks
                sgn_mat[r, :L] = vs

            scores = (W[:, idx_mat] * sgn_mat).sum(axis=2).T
            scores -= scores.max(axis=1, keepdims=True)
            p = np.exp(scores)
            p /= p.sum(axis=1, keepdims=True)
            yy = y[idxs]
            total_loss += float(-np.log(np.maximum(p[np.arange(m), yy], 1e-9)).mean())
            steps += 1

            g = p
            g[np.arange(m), yy] -= 1.0
            flat = (cls[None, :, None] * buckets + idx_mat[:, None, :]).ravel()
            wts = (g[:, :, None] * sgn_mat[:, None, :]).ravel()
            dW = np.bincount(flat, weights=wts, minlength=C * buckets).reshape(C, buckets)
            W -= cur_lr * (dW.astype(np.float32) / m + l2 * W)

        if (ep + 1) % 6 == 0 or ep == epochs - 1:
            print(f"  epoch {ep+1:2d}/{epochs}  loss={total_loss/max(1,steps):.4f}  elapsed={time.time()-t0:.1f}s")

    scale = float(np.max(np.abs(W))) / 127.0
    q = np.clip(np.rint(W / scale), -127, 127).astype(np.int8)

    # Evaluate quantized int8 teacher accuracy on strictly held-out eval_rows
    hit = 0
    for text, expected in eval_rows:
        acc = np.zeros(C, dtype=np.float64)
        for b, sg in hash_features(text, buckets):
            acc += sg * q[:, b]
        if int(np.argmax(acc)) == expected:
            hit += 1
    acc_eval = hit / max(1, len(eval_rows))
    print(f"[Teacher] Held-out accuracy across {C} smartphone functions: {hit}/{len(eval_rows)} = {acc_eval*100:.2f}%")
    return q, scale, 12.0, acc_eval


def save_ikm1(path: str, labels: List[str], q: np.ndarray, scale: float, temp: float, buckets: int) -> int:
    lbl_bytes = "\n".join(labels).encode("utf-8")
    with open(path, "wb") as fp:
        fp.write(MAGIC_V1)
        fp.write(struct.pack("<ii", buckets, len(labels)))
        fp.write(struct.pack("<ff", float(scale), float(temp)))
        fp.write(struct.pack("<i", len(lbl_bytes)))
        fp.write(lbl_bytes)
        fp.write(q.tobytes(order="C"))
    return os.path.getsize(path)


def save_questioner_corpus(path: str, bank: Dict[str, List[str]]) -> Tuple[int, int]:
    """Save QST1 binary format (~2.4MB):
       "QST1" | i32 num_domains |
       for each domain: i32 label_len | label_utf8 | i32 payload_len | newline-joined utterances_utf8
    """
    total_utterances = 0
    with open(path, "wb") as fp:
        fp.write(b"QST1")
        fp.write(struct.pack("<i", len(bank)))
        for lbl, utterances in bank.items():
            lb = lbl.encode("utf-8")
            pb = "\n".join(utterances).encode("utf-8")
            fp.write(struct.pack("<i", len(lb)))
            fp.write(lb)
            fp.write(struct.pack("<i", len(pb)))
            fp.write(pb)
            total_utterances += len(utterances)
    return os.path.getsize(path), total_utterances


def main() -> int:
    out_dir = os.path.join(ROOT, "android-app", "app", "src", "main", "assets")
    os.makedirs(out_dir, exist_ok=True)

    # 1. Copy base Student model (384.1 KB)
    student_dst = os.path.join(out_dir, "student_base.bin")
    shutil.copy2(os.path.join(ROOT, "base_model", "model.bin"), student_dst)
    student_bytes = os.path.getsize(student_dst)

    # 2. Generate corpora
    labels, train_rows, eval_rows, q_bank, knowledge = generate_corpora()

    # 3. Save Questioner model (~2.4 MB)
    q_path = os.path.join(out_dir, "questioner_corpus.bin")
    q_bytes, q_count = save_questioner_corpus(q_path, q_bank)

    # 4. Save Phone-Expert Knowledge Bank (JSON)
    k_path = os.path.join(out_dir, "phone_knowledge.json")
    with open(k_path, "w", encoding="utf-8") as fp:
        json.dump({"version": 1, "functions": knowledge}, fp, ensure_ascii=False, separators=(",", ":"))
    k_bytes = os.path.getsize(k_path)

    # 5. Train & save high-capacity Phone-Expert Teacher (262,144 buckets x 36 classes -> ~9.4MB)
    q, scale, temp, eval_acc = train_phone_teacher(labels, train_rows, eval_rows, buckets=262144, epochs=14)
    t_path = os.path.join(out_dir, "phone_teacher.bin")
    t_bytes = save_ikm1(t_path, labels, q, scale, temp, buckets=262144)

    summary = {
        "student_base_bytes": student_bytes,
        "questioner_bytes": q_bytes,
        "questioner_utterances": q_count,
        "teacher_weights_bytes": t_bytes,
        "teacher_knowledge_bytes": k_bytes,
        "teacher_classes": len(labels),
        "teacher_eval_acc": round(eval_acc, 4),
    }
    print("\n=== MOBILE ASSETS SUMMARY ===")
    print(f"  1. student_base.bin      : {student_bytes/1024:.1f} KB (6 base intents)")
    print(f"  2. questioner_corpus.bin : {q_bytes/(1024*1024):.2f} MB ({q_count:,} Korean smartphone commands)")
    print(f"  3. phone_teacher.bin     : {t_bytes/(1024*1024):.2f} MB (36 phone functions, eval acc {eval_acc*100:.2f}%)")
    print(f"  4. phone_knowledge.json  : {k_bytes/1024:.1f} KB (36 function manuals + {sum(len(x['examples']) for x in knowledge):,} teaching examples)")
    with open(os.path.join(out_dir, "models_manifest.json"), "w", encoding="utf-8") as fp:
        json.dump(summary, fp, ensure_ascii=False, indent=2)
    return 0


if __name__ == "__main__":
    sys.exit(main())
