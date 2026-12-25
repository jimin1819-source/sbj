package com.sbj.photocleaner

/** 국내 주소를 도·광역시 이름으로 묶는다. */
object Regions {
    // 주소 서비스마다 강원도/강원특별자치도처럼 표기가 달라 앞부분으로 찾는다
    private val names = listOf(
        "서울" to "서울", "부산" to "부산", "대구" to "대구", "인천" to "인천", "광주" to "광주",
        "대전" to "대전", "울산" to "울산", "세종" to "세종", "경기" to "경기도", "강원" to "강원도",
        "충청북" to "충청북도", "충북" to "충청북도", "충청남" to "충청남도", "충남" to "충청남도",
        "전라북" to "전라북도", "전북" to "전라북도", "전라남" to "전라남도", "전남" to "전라남도",
        "경상북" to "경상북도", "경북" to "경상북도", "경상남" to "경상남도", "경남" to "경상남도",
        "제주" to "제주도",
    )

    fun province(adminArea: String?): String? =
        adminArea?.trim()?.let { area -> names.firstOrNull { area.startsWith(it.first) }?.second }

    /** 행정구역 칸이 비어 오면 "대한민국 경기도 수원시 …" 같은 전체 주소의 앞부분에서 찾는다. */
    fun korean(adminArea: String?, addressLine: String?): String? =
        province(adminArea)
            ?: province(addressLine?.trim()?.removePrefix("대한민국"))
            ?: adminArea?.takeIf { it.isNotBlank() }
}
