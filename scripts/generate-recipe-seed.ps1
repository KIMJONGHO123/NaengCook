# 농식품공공데이터포털 레시피 API 3종을 내려받아 Flyway 시드 SQL(V3)을 만든다.
#   226: 레시피 기본정보, 227: 레시피 재료정보, 228: 레시피 과정정보
# 인증키는 루트 .env의 MAFRA_API_KEY에서 읽으며 화면에 출력하지 않는다.
# 생성된 SQL은 커밋하므로 서버 실행과 테스트에는 인증키가 필요 없다.
# 사용: powershell -ExecutionPolicy Bypass -File scripts/generate-recipe-seed.ps1 [-CacheDir <폴더>]
#   -CacheDir: 내려받은 JSON을 저장/재사용할 폴더(선택).
# 주의: 이 파일은 Windows PowerShell 5.1에서 한글이 깨지지 않도록 UTF-8(BOM)으로 저장한다.
param(
  [string]$OutFile = (Join-Path $PSScriptRoot '..\apps\server\src\main\resources\db\migration\V3__recipe_seed_data.sql'),
  [string]$CacheDir
)
$ErrorActionPreference = 'Stop'
$utf8 = New-Object System.Text.UTF8Encoding $false

# ---------------------------------------------------------------- 데이터 받기
$Grids = [ordered]@{ basic = '226'; ingredient = '227'; step = '228' }

function Get-ApiKey {
  $envFile = Join-Path $PSScriptRoot '..\.env'
  if (-not (Test-Path $envFile)) { throw '.env 파일이 없습니다. 루트 .env에 MAFRA_API_KEY를 넣으세요.' }
  $line = Get-Content $envFile | Where-Object { $_ -match '^\s*MAFRA_API_KEY\s*=' } | Select-Object -First 1
  if (-not $line) { throw '.env에 MAFRA_API_KEY가 없습니다.' }
  return ($line -split '=', 2)[1].Trim()
}

function Get-Grid([string]$grid, [string]$key) {
  $name = "Grid_20150827000000000${grid}_1"
  $rows = New-Object System.Collections.ArrayList
  $start = 1; $total = 1
  while ($start -le $total) {
    $end = $start + 999
    $res = Invoke-WebRequest -UseBasicParsing -TimeoutSec 60 "http://211.237.50.150:7080/openapi/$key/json/$name/$start/$end"
    $json = $utf8.GetString($res.RawContentStream.ToArray()) | ConvertFrom-Json
    $body = $json.$name
    if (-not $body -or $body.result.code -ne 'INFO-000') { throw "API 호출 실패: Grid $grid" }
    $total = [int]$body.totalCnt
    foreach ($r in $body.row) { [void]$rows.Add($r) }
    $start = $end + 1
  }
  return ,$rows
}

$data = @{}
$key = $null
foreach ($k in $Grids.Keys) {
  $cache = if ($CacheDir) { Join-Path $CacheDir "$($Grids[$k]).json" } else { $null }
  if ($cache -and (Test-Path $cache)) {
    $data[$k] = [IO.File]::ReadAllText($cache, $utf8) | ConvertFrom-Json
  } else {
    if (-not $key) { $key = Get-ApiKey }
    $data[$k] = Get-Grid $Grids[$k] $key
    if ($cache) {
      New-Item -ItemType Directory -Force $CacheDir | Out-Null
      [IO.File]::WriteAllText($cache, ($data[$k] | ConvertTo-Json -Depth 5 -Compress), $utf8)
    }
  }
  Write-Host "Grid $($Grids[$k]): $(@($data[$k]).Count)행"
}

# ---------------------------------------------------------------- 재료명 정규화
# 여러 재료가 한 칸에 적혔거나 설명이 붙은 이름 -> 기준 이름 목록
$Split = @{
  '소금, 후추' = @('소금', '후춧가루'); '후추, 식용유' = @('후춧가루', '식용유')
  '식용유/소금/참기름/잣가루' = @('식용유', '소금', '참기름', '잣가루')
  '홍피망, 청피망 각각' = @('홍피망', '청피망'); '빨강파프리카·노랑 파프리카·청피망' = @('파프리카', '청피망')
  '굵은소금·후춧가루' = @('소금', '후춧가루'); '노랑/빨강 파프리카' = @('파프리카'); '무,래디쉬' = @('무')
  '소금약간' = @('소금'); '생수 반컵' = @('물'); '우유 적당량' = @('우유'); '적당량의 물' = @('물')
  '정수물 또는 닭육수' = @('닭육수'); '육수 및 생수' = @('육수'); '생수 또는 분유물(모유)' = @('물')
  '물(쇠고기육수)' = @('쇠고기육수'); '정수물(쇠고기육수)' = @('쇠고기육수'); '정제수(생수)' = @('물')
  '쇠고기(안심 또는 등심)' = @('쇠고기'); '쇠고기(힘줄없는부위)' = @('쇠고기')
  '다짐육(소고기)' = @('쇠고기'); '다짐육(돼지고기)' = @('돼지고기'); '다짐육' = @('돼지고기')
  '슈레드 치즈(모짜렐라치즈)' = @('모짜렐라치즈'); '진밥(멥쌀+찹쌀)' = @('밥'); '볶은 흑임자(검은깨)' = @('흑임자')
  '애호박(속살)' = @('애호박'); '허브(민트)' = @('민트'); '비트 간 것' = @('비트'); '찐옥수수 알갱이' = @('옥수수')
}
# 요리 재료가 아닌 항목(조리 도구 등)
$Drop = @('무명실', '은박컵', '랩', '숯', '꼬치')
# 표기 차이, 오타, 손질 방식만 다른 이름 -> 기준 이름 (사용자 입력용 별칭으로도 저장)
$Alias = @{
  '달걀' = '계란'; '달걀노른자' = '계란노른자'; '돼기고기' = '돼지고기'; '소고기' = '쇠고기'
  '다진쇠고기' = '쇠고기'; '채썬쇠고기' = '쇠고기'; '다진돼지고기' = '돼지고기'; '돼지고기안심' = '돼지고기'
  '닭' = '닭고기'; '닭살' = '닭고기'
  '다진마늘' = '마늘'; '다진 마늘' = '마늘'; '간마늘' = '마늘'; '저민마늘' = '마늘'; '채썬마늘' = '마늘'; '통마늘' = '마늘'
  '다진생강' = '생강'; '다진생각' = '생강'; '간생강' = '생강'; '채썬생강' = '생강'; '통생강' = '생강'
  '다진양파' = '양파'; '파' = '대파'; '다진파' = '대파'; '다진대파' = '대파'; '대파 대' = '대파'; '육수용 대파' = '대파'
  '굵은파' = '대파'; '통파' = '대파'; '가는파' = '실파'; '다진쪽파' = '쪽파'; '다진식파' = '쪽파'
  '다진홍고추' = '홍고추'; '붉은 고추' = '홍고추'; '다진청고추' = '청고추'; '다진풋고추' = '풋고추'; '다진고추' = '고추'
  '브로코리' = '브로콜리'; '샐러리' = '셀러리'; '숙주나물' = '숙주'; '양송이' = '양송이버섯'; '표고' = '표고버섯'
  '말린 표고버섯' = '말린표고버섯'; '상추잎' = '상추'; '꽃상추' = '상추'; '양배추잎' = '양배추'; '들깻잎' = '깻잎'
  '적채' = '적양배추'; '적양배추잎' = '적양배추'; '근대잎' = '근대'; '배추잎' = '배춧잎'; '김치잎' = '김칫잎'
  '배추김치' = '김치'; '신김치' = '김치'
  '불린쌀' = '쌀'; '불린 쌀' = '쌀'; '멥쌀' = '쌀'; '불린 멥쌀' = '쌀'; '참쌀' = '찹쌀'; '불린 찹쌀' = '찹쌀'
  '불린 흑미' = '흑미'; '찬밥' = '밥'; '진밥' = '밥'
  '생굴' = '굴'; '생새우' = '새우'; '중새우' = '새우'; '잔새우' = '새우'; '중새우살' = '새우'; '새우살' = '새우'
  '칵테일새우' = '새우'; '말린새우' = '마른새우'; '생대구' = '대구'; '대구살' = '대구'; '동태살' = '동태'; '아구' = '아귀'
  '조개살' = '조갯살'; '흰살 생선' = '흰살생선'; '국멸치' = '멸치'; '국물용멸치' = '멸치'; '육수용멸치' = '멸치'
  '국물용 다시마' = '다시마'; '쌈다시마' = '다시마'
  '소급' = '소금'; '꽃소금' = '소금'; '굵은소금' = '소금'; '고운소금' = '소금'; '볶은소금' = '소금'; '흰설탕' = '설탕'
  '후추' = '후춧가루'; '고추가루' = '고춧가루'; '고춧기름' = '고추기름'; '올리브유' = '올리브오일'
  '토마토케찹' = '토마토케첩'; '케첩' = '토마토케첩'; '마요네스' = '마요네즈'
  '머스타드' = '머스터드'; '머드터드' = '머스터드'; '허니머스터드' = '허니머스타드'
  '가쯔오브시' = '가쓰오부시'; '가쓰오브시' = '가쓰오부시'; '가쓰오브시국물' = '가쓰오부시국물'
  '월계수 잎' = '월계수잎'; '들깨가루' = '들깻가루'; '피쉬소스' = '피시소스'
  '파마르산치즈' = '파마산치즈'; '파마산치즈치즈' = '파마산치즈'; '아가용 치즈' = '아가용치즈'
  '콘프레이크' = '콘플레이크'; '토마토페스트' = '토마토페이스트'; '쇠고기 육수' = '쇠고기육수'; '닭 육수' = '닭육수'
  '트레비스' = '트레비소'; '생수' = '물'; '육수용 물' = '물'; '정수물' = '물'; '녹말가루' = '녹말'; '배주머니' = '배'; '육수용 무' = '무'
}

function Get-CanonicalNames([string]$raw) {
  $n = ($raw -replace '^\s*\[[^\]]*\]\s*', '').Trim()
  if ($Split.ContainsKey($n)) { return @($Split[$n]) }
  if ($Drop -contains $n) { return @() }
  if ($Alias.ContainsKey($n)) { return @($Alias[$n]) }
  return @($n)
}

# 냉장고에 없어도 되는 기본 양념·물. API에서 주재료로 와도 선택 재료로 저장한다.
$Pantry = @('물', '얼음', '얼음물', '찬물', '소금', '설탕', '후춧가루', '흰후춧가루', '통후추', '식용유', '참기름',
  '들기름', '간장', '진간장', '국간장', '식초', '깨소금', '통깨', '깨', '참깨', '맛술', '청주', '정종', '미림',
  '물엿', '고춧가루', '육수', '다시마')

# ---------------------------------------------------------------- 카테고리 분류
# 위에서부터 처음 맞는 규칙을 쓴다. 맞는 규칙이 없으면 채소류다.
$CategoryOverride = @{
  '땅콩버터' = '기타'; '그라나 빠다노' = '유제품'; '은행' = '기타'; '배' = '과일류'; '체리알' = '과일류'
  '훈제연어' = '가공식품'; '참치' = '가공식품'; '오징어채' = '기타'; '마른오징어' = '기타'; '골뱅이' = '수산물'
  '콩나물' = '두부·콩류'; '취나물' = '채소류'; '참나물' = '채소류'; '돛나물' = '채소류'; '겨자잎' = '채소류'
  '껍질콩' = '채소류'; '풋콩' = '채소류'; '완두콩' = '채소류'; '옥수수' = '채소류'; '맛살조개' = '수산물'
  '초생강' = '가공식품'; '절임무' = '가공식품'; '홀토마토' = '가공식품'; '스위트콘' = '가공식품'
  '가다랑이포' = '기타'; '가쓰오부시' = '기타'; '강력분' = '기타'; '매실액' = '기타'; '미소' = '기타'
  '슈가파우더' = '기타'; '시판용장국' = '기타'; '실고추' = '기타'; '타바스코' = '기타'; '허브솔트' = '기타'
  '삭힌고추' = '기타'; '레몬드레싱' = '기타'; '레몬주스' = '기타'; '오렌지마멀레이드' = '기타'
}
$CategoryRules = @(
  @('조리식품', '^(장조림|고기산적|토란탕|계란후라이|삶은계란|초밥|고사리나물|시금치나물|도라지나물)$'),
  @('가공식품', '(햄|소시지|베이컨|어묵|맛살|통조림|참치캔|단무지|피클|만두피|냉동만두|춘권피|라이스페이퍼|떡$|인절미|묵$|곤약|순대|식빵|바게트|모닝빵|꽃빵|우무|우묵|오보로|사우어크라우트)'),
  @('유제품', '(우유|치즈|버터|생크림|요구르트|요거트|사워크림)'),
  @('기타', '(가루|소금|설탕|간장|기름|오일|식용유|유$|식초|초$|소스|젓|즙|물$|육수|국물|스톡|술|미림|와인|청주|정종|케첩|마요네|머스|겨자|와사비|고추냉이|꿀|물엿|조청|시럽|엿기름|후추|깨|^잣|쌀|밥|면$|국수|당면|라면|스파게티|파스타|페투치네|녹말|전분|이스트|조미료|미원|맛선생|국선생|다시마|미역|김$|파래|해초|멸치|북어|마른|말린|^건|곶감|견과|호두|아몬드|땅콩|호박씨|팥|녹두|메주|콩$|장$|김치|김칫잎|장아찌|무말랭이|우거지|시래기|박고지|카레|수프|페스토|케이퍼|올리브|계피|정향|팔각|넛맥|월계수|오레가노|산초|치자|간수|솔잎|양념|얼음|사이다|탄산수|홍차|녹차|초콜릿|콘플레이크|흑미|보리|수수|차조|^조$|오곡|누룽지|흑임자|밤$|잣$)'),
  @('달걀류', '(계란|달걀|메추리알)'),
  @('두부·콩류', '(두부|콩나물|숙주|유부|콩비지)'),
  @('가금류', '(닭|오리)'),
  @('수산물', '(오징어|새우|대하|낙지|쭈꾸미|문어|꼴뚜기|조개|조갯살|바지락|홍합|^굴$|전복|꽃게|^게$|게살|고등어|꽁치|갈치|조기|생태|동태|대구|코다리|장어|연어|송어|광어|도미|메기|잉어|아귀|전어|미더덕|해파리|해삼|가리비|재첩|피조개|소라|명란|날치알|청어알|생선)'),
  @('육류', '(쇠고기|돼지|안심|등심|양지|사태|갈비|곱창|도가니|사골|꼬리|쇠뼈|잡뼈|육회|선지|^양$|볼살)'),
  @('버섯류', '(버섯|표고|양송이)'),
  @('과일류', '(사과|레몬|라임|오렌지|자몽|딸기|포도|바나나|키위|파인애플|체리|블루베리|아보카도|대추|후루츠)')
)

function Get-Category([string]$name) {
  if ($CategoryOverride.ContainsKey($name)) { return $CategoryOverride[$name] }
  foreach ($rule in $CategoryRules) { if ($name -match $rule[1]) { return $rule[0] } }
  return '채소류'
}

# ---------------------------------------------------------------- 용량 해석
# '200g' -> 200, g / '1/2모' -> 0.5, 모 / '약간', '1~2개' -> 수량·단위 없음(원문은 amount에 보관)
function Get-Quantity([string]$text) {
  $t = ($text -replace '\([^)]*\)', '').Trim()
  $q = $null; $rest = $null
  if ($t -match '^(\d+)\s*/\s*(\d+)\s*(.*)$') {
    if ([double]$Matches[2] -ne 0) { $q = [double]$Matches[1] / [double]$Matches[2]; $rest = $Matches[3] }
  } elseif ($t -match '^(\d+(?:\.\d+)?)\s*(.*)$') {
    $q = [double]$Matches[1]; $rest = $Matches[2]
  }
  if ($null -eq $q -or $q -le 0) { return $null }
  $unit = $rest.Trim()
  if ($unit -match '[\d~\-/,]' -or $unit.Length -gt 20) { return $null }
  if ($unit -eq '') { $unit = $null }
  return @{ quantity = [math]::Round($q, 2); unit = $unit }
}
# 냉장고 보유 단위로 쓸 만한 단위만 기본 단위로 삼는다(큰술·컵 같은 계량 단위 제외).
$StockUnits = @('개', 'g', 'kg', 'ml', 'L', '모', '마리', '봉', '봉지', '쪽', '뿌리', '장', '줌', '단', '팩', '통', '송이', '포기', '대', '알', '캔', '공기')

# ---------------------------------------------------------------- 가공
function Sql([object]$v) {
  if ($null -eq $v) { return 'NULL' }
  $s = [string]$v
  if ($s.Contains('\')) { throw "역슬래시가 포함된 값은 MySQL과 H2에서 다르게 해석됩니다: $s" }
  return "'" + $s.Replace("'", "''") + "'"
}
function Blank([object]$v) { $s = ([string]$v).Trim(); if ($s) { $s } else { $null } }

$recipeIds = @{}
foreach ($b in $data.basic) { $recipeIds[[int]$b.RECIPE_ID] = $true }

# 레시피별 재료(정규화 후 같은 재료는 하나로 합침)
$ingredientUnits = @{}     # 이름 -> @{단위 -> 횟수}
$recipeIngredients = [ordered]@{}   # "recipeId|name" -> 행
$aliasRows = @{}           # 별칭 -> 기준 이름
foreach ($r in ($data.ingredient | Sort-Object { [int]$_.RECIPE_ID }, { [int]$_.IRDNT_SN })) {
  $rid = [int]$r.RECIPE_ID
  if (-not $recipeIds.ContainsKey($rid)) { continue }
  $rawName = ($r.IRDNT_NM -replace '^\s*\[[^\]]*\]\s*', '').Trim()
  $names = Get-CanonicalNames $r.IRDNT_NM
  foreach ($name in $names) {
    if ($rawName -ne $name -and $names.Count -eq 1 -and -not $Split.ContainsKey($rawName)) { $aliasRows[$rawName] = $name }
    $required = ($r.IRDNT_TY_NM.Trim() -eq '주재료') -and ($Pantry -notcontains $name)
    $amount = Blank $r.IRDNT_CPCTY
    $parsed = if ($amount -and $names.Count -eq 1) { Get-Quantity $amount } else { $null }
    $k = "$rid|$name"
    if ($recipeIngredients.Contains($k)) {
      if ($required) { $recipeIngredients[$k].required = $true }
      continue
    }
    $recipeIngredients[$k] = @{ recipe = $rid; name = $name; required = $required; amount = $amount
      quantity = $(if ($parsed) { $parsed.quantity }); unit = $(if ($parsed) { $parsed.unit }); order = [int]$r.IRDNT_SN }
    if ($parsed -and $parsed.unit -and ($StockUnits -contains $parsed.unit)) {
      if (-not $ingredientUnits.ContainsKey($name)) { $ingredientUnits[$name] = @{} }
      $ingredientUnits[$name][$parsed.unit] = 1 + [int]$ingredientUnits[$name][$parsed.unit]
    }
  }
}

$ingredientNames = @($recipeIngredients.Values | ForEach-Object { $_.name } | Sort-Object -Unique)
$sortedNames = [string[]]$ingredientNames
[Array]::Sort($sortedNames, [StringComparer]::Ordinal)
$ingredientId = @{}
$i = 0
foreach ($n in $sortedNames) { $i++; $ingredientId[$n] = $i }
foreach ($a in @($aliasRows.Keys)) { if ($ingredientId.ContainsKey($a)) { $aliasRows.Remove($a) } }

# 단계: 순서대로 줄바꿈으로 잇고, 팁이 있으면 같은 줄 끝에 붙인다.
$steps = @{}
foreach ($s in ($data.step | Sort-Object { [int]$_.RECIPE_ID }, { [int]$_.COOKING_NO })) {
  $rid = [int]$s.RECIPE_ID
  $line = ([string]$s.COOKING_DC -replace '\s*[\r\n]+\s*', ' ').Trim()
  $tip = ([string]$s.STEP_TIP -replace '\s*[\r\n]+\s*', ' ').Trim()
  if ($tip) { $line = "$line (팁: $tip)" }
  if (-not $line) { continue }
  if (-not $steps.ContainsKey($rid)) { $steps[$rid] = New-Object System.Collections.ArrayList }
  [void]$steps[$rid].Add($line)
}

# ---------------------------------------------------------------- SQL 쓰기
$sb = New-Object System.Text.StringBuilder
function Add-Insert([string]$head, [System.Collections.IList]$values) {
  for ($o = 0; $o -lt $values.Count; $o += 200) {
    $chunk = $values[$o..([Math]::Min($o + 199, $values.Count - 1))]
    [void]$sb.AppendLine($head)
    [void]$sb.AppendLine('  ' + ($chunk -join ",`n  ") + ';')
    [void]$sb.AppendLine()
  }
}
[void]$sb.AppendLine('-- 자동 생성 파일: scripts/generate-recipe-seed.ps1')
[void]$sb.AppendLine('-- 출처: 농림축산식품부 농식품공공데이터포털 레시피 기본정보·재료정보·과정정보 API')
[void]$sb.AppendLine('-- 직접 고치지 말고 스크립트를 고쳐 새 버전 파일로 다시 만든다.')
[void]$sb.AppendLine()

$vals = New-Object System.Collections.ArrayList
foreach ($n in $sortedNames) {
  $unit = $null
  if ($ingredientUnits.ContainsKey($n)) {
    $unit = ($ingredientUnits[$n].GetEnumerator() | Sort-Object -Property @{ Expression = 'Value'; Descending = $true }, @{ Expression = 'Key' } | Select-Object -First 1).Key
  }
  [void]$vals.Add("($($ingredientId[$n]), $(Sql $n), $(Sql (Get-Category $n)), NULL, $(Sql $unit), NULL)")
}
Add-Insert 'INSERT INTO ingredients (id, name, category, default_days, default_unit, storage_guide) VALUES' $vals

$vals = New-Object System.Collections.ArrayList
foreach ($a in ($aliasRows.Keys | Sort-Object)) { [void]$vals.Add("($(Sql $a), $($ingredientId[$aliasRows[$a]]))") }
if ($vals.Count) { Add-Insert 'INSERT INTO ingredient_aliases (alias, ingredient_id) VALUES' $vals }

$vals = New-Object System.Collections.ArrayList
foreach ($b in ($data.basic | Sort-Object { [int]$_.RECIPE_ID })) {
  $rid = [int]$b.RECIPE_ID
  $text = if ($steps.ContainsKey($rid)) { $steps[$rid] -join "`n" } else { '' }
  [void]$vals.Add("($rid, $(Sql $b.RECIPE_NM_KO.Trim()), $(Sql $text), $(Sql (Blank $b.SUMRY)), $(Sql (Blank $b.NATION_CODE)), $(Sql (Blank $b.NATION_NM)), $(Sql (Blank $b.TY_CODE)), $(Sql (Blank $b.TY_NM)), $(Sql (Blank $b.COOKING_TIME)), $(Sql (Blank $b.CALORIE)), $(Sql (Blank $b.QNT)), $(Sql (Blank $b.LEVEL_NM)), $(Sql (Blank $b.IRDNT_CODE)), $(Sql (Blank $b.PC_NM)))")
}
Add-Insert 'INSERT INTO recipes (id, name, instructions, summary, nation_code, nation_name, type_code, type_name, cooking_time, calorie, serving, level_name, main_ingredient_type, price) VALUES' $vals

$vals = New-Object System.Collections.ArrayList
foreach ($ri in $recipeIngredients.Values) {
  $q = if ($null -ne $ri.quantity) { ([double]$ri.quantity).ToString([Globalization.CultureInfo]::InvariantCulture) } else { 'NULL' }
  $req = if ($ri.required) { 'TRUE' } else { 'FALSE' }
  [void]$vals.Add("($($ri.recipe), $($ingredientId[$ri.name]), $q, $(Sql $ri.unit), $req, $(Sql $ri.amount), $($ri.order))")
}
Add-Insert 'INSERT INTO recipe_ingredients (recipe_id, ingredient_id, quantity, unit, is_required, amount, sort_order) VALUES' $vals

$outPath = [IO.Path]::GetFullPath($OutFile)
[IO.File]::WriteAllText($outPath, $sb.ToString(), $utf8)

$noRequired = @($recipeIds.Keys | Where-Object { $id = $_; -not ($recipeIngredients.Values | Where-Object { $_.recipe -eq $id -and $_.required }) })
Write-Host "재료 $($sortedNames.Count)개, 별칭 $($aliasRows.Count)개, 레시피 $(@($data.basic).Count)개, 레시피 재료 $($recipeIngredients.Count)행"
if ($noRequired.Count) { Write-Host "필수 재료가 없는 레시피: $($noRequired.Count)개 (추천 대상에서 빠짐)" }
Write-Host "작성: $outPath"
