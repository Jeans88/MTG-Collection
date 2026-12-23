//! Eleven app languages, the same list as the web version
//! (Jens, 23.12.2026: suddenly only two were left in the Rust
//! client, restore all eleven): English, Deutsch, Español,
//! Français, Italiano, Português, 日本語, 한국어, Русский,
//! 简体中文, 繁體中文.
//!
//! Call sites keep their English/German pair (`t(en, de)`); this
//! table adds the other nine languages keyed by the exact English
//! text. Card names and card texts are data and are never
//! translated here. Type and colour names use the official
//! Magic: The Gathering terms of each language.

/// (code, own name) in web-version order.
pub const LANGUAGES: [(&str, &str); 11] = [
    ("en", "English"),
    ("de", "Deutsch"),
    ("es", "Español"),
    ("fr", "Français"),
    ("it", "Italiano"),
    ("pt", "Português"),
    ("ja", "日本語"),
    ("ko", "한국어"),
    ("ru", "Русский"),
    ("zh-Hans", "简体中文"),
    ("zh-Hant", "繁體中文"),
];

pub fn is_known(code: &str) -> bool {
    LANGUAGES.iter().any(|(c, _)| *c == code)
}

/// Translate `en` (with German `de` from the call site) into
/// `lang`. Unknown language or missing row falls back to the
/// English text, never to an invented one.
pub fn translate<'a>(lang: &str, en: &'a str, de: &'a str) -> &'a str {
    match lang {
        "en" => en,
        "de" => de,
        _ => {
            let col = match lang {
                "es" => 1,
                "fr" => 2,
                "it" => 3,
                "pt" => 4,
                "ja" => 5,
                "ko" => 6,
                "ru" => 7,
                "zh-Hans" => 8,
                "zh-Hant" => 9,
                _ => return en,
            };
            for row in TABLE {
                if row[0] == en {
                    return row[col];
                }
            }
            en
        }
    }
}

// Columns: en, es, fr, it, pt, ja, ko, ru, zh-Hans, zh-Hant.
// (German comes from the call site, English is the key.)
static TABLE: &[[&str; 10]] = &[
    ["COLLECTION", "COLECCIÓN", "COLLECTION", "COLLEZIONE", "COLEÇÃO", "コレクション", "컬렉션", "КОЛЛЕКЦИЯ", "收藏", "收藏"],
    ["Sync", "Sincronizar", "Synchro", "Sincronizza", "Sincronizar", "同期", "동기화", "Синхронизация", "同步", "同步"],
    ["Export", "Exportar", "Exporter", "Esporta", "Exportar", "エクスポート", "내보내기", "Экспорт", "导出", "匯出"],
    ["Zoom", "Ampliar", "Zoom", "Zoom", "Ampliar", "ズーム", "확대", "Масштаб", "缩放", "縮放"],
    ["yes", "sí", "oui", "sì", "sim", "はい", "예", "да", "是", "是"],
    ["no", "no", "non", "no", "não", "いいえ", "아니요", "нет", "否", "否"],
    ["Mana", "Maná", "Mana", "Mana", "Mana", "マナ", "마나", "Мана", "法术力", "魔法力"],
    ["Settings", "Ajustes", "Réglages", "Impostazioni", "Definições", "設定", "설정", "Настройки", "设置", "設定"],
    ["Language", "Idioma", "Langue", "Lingua", "Idioma", "言語", "언어", "Язык", "语言", "語言"],
    ["Currency", "Moneda", "Devise", "Valuta", "Moeda", "通貨", "통화", "Валюта", "货币", "貨幣"],
    ["Scan", "Escanear", "Scanner", "Scansiona", "Digitalizar", "スキャン", "스캔", "Сканировать", "扫描", "掃描"],
    ["Scan (camera stays on phone/web)", "Escanear (la cámara queda en el móvil/web)", "Scanner (la caméra reste sur le téléphone/web)", "Scansiona (la fotocamera resta su telefono/web)", "Digitalizar (a câmara fica no telemóvel/web)", "スキャン（カメラはスマホ／Webのまま）", "스캔 (카메라는 휴대폰/웹에 있음)", "Сканировать (камера остаётся на телефоне/в вебе)", "扫描（相机仍在手机/网页端）", "掃描（相機仍在手機/網頁端）"],
    ["Add manually", "Añadir manualmente", "Ajouter manuellement", "Aggiungi manualmente", "Adicionar manualmente", "手動で追加", "수동으로 추가", "Добавить вручную", "手动添加", "手動新增"],
    ["+ Add manually", "+ Añadir manualmente", "+ Ajouter manuellement", "+ Aggiungi manualmente", "+ Adicionar manualmente", "+ 手動で追加", "+ 수동으로 추가", "+ Добавить вручную", "+ 手动添加", "+ 手動新增"],
    ["cards", "cartas", "cartes", "carte", "cartas", "枚", "장", "карт", "张牌", "張牌"],
    ["different", "distintas", "différentes", "diverse", "diferentes", "種類", "종류", "разных", "种", "種"],
    ["without price", "sin precio", "sans prix", "senza prezzo", "sem preço", "価格なし", "가격 없음", "без цены", "无价格", "無價格"],
    ["Search collection …", "Buscar en la colección …", "Rechercher dans la collection …", "Cerca nella collezione …", "Pesquisar na coleção …", "コレクションを検索 …", "컬렉션 검색 …", "Поиск по коллекции …", "搜索收藏 …", "搜尋收藏 …"],
    ["Sort", "Ordenar", "Trier", "Ordina", "Ordenar", "並べ替え", "정렬", "Сортировка", "排序", "排序"],
    ["All", "Todas", "Toutes", "Tutte", "Todas", "すべて", "전체", "Все", "全部", "全部"],
    ["All types", "Todos los tipos", "Tous les types", "Tutti i tipi", "Todos os tipos", "すべてのタイプ", "모든 유형", "Все типы", "所有类型", "所有類型"],
    ["Reset filters", "Restablecer filtros", "Réinitialiser les filtres", "Reimposta filtri", "Repor filtros", "フィルターをリセット", "필터 초기화", "Сбросить фильтры", "重置筛选", "重設篩選"],
    ["No cards yet", "Aún no hay cartas", "Aucune carte pour l'instant", "Ancora nessuna carta", "Ainda sem cartas", "まだカードがありません", "아직 카드가 없습니다", "Пока нет карт", "尚无卡牌", "尚無卡牌"],
    ["No cards match the current filter.", "Ninguna carta coincide con el filtro actual.", "Aucune carte ne correspond au filtre actuel.", "Nessuna carta corrisponde al filtro attuale.", "Nenhuma carta corresponde ao filtro atual.", "現在のフィルターに合うカードがありません。", "현재 필터와 일치하는 카드가 없습니다.", "Нет карт, подходящих под текущий фильтр.", "没有符合当前筛选的卡牌。", "沒有符合目前篩選的卡牌。"],
    ["Or add manually with +", "O añade manualmente con +", "Ou ajoute manuellement avec +", "Oppure aggiungi manualmente con +", "Ou adiciona manualmente com +", "または + で手動追加", "또는 + 로 수동 추가", "Или добавьте вручную кнопкой +", "或用 + 手动添加", "或用 + 手動新增"],
    ["Export CSV", "Exportar CSV", "Exporter en CSV", "Esporta CSV", "Exportar CSV", "CSVをエクスポート", "CSV 내보내기", "Экспорт CSV", "导出 CSV", "匯出 CSV"],
    ["Export text list", "Exportar lista de texto", "Exporter la liste texte", "Esporta elenco testuale", "Exportar lista de texto", "テキストリストをエクスポート", "텍스트 목록 내보내기", "Экспорт текстового списка", "导出文本列表", "匯出文字清單"],
    ["Save to:", "Guardar en:", "Enregistrer sous :", "Salva in:", "Guardar em:", "保存先：", "저장 위치:", "Сохранить в:", "保存到：", "儲存至："],
    ["Choose folder …", "Elegir carpeta …", "Choisir un dossier …", "Scegli cartella …", "Escolher pasta …", "フォルダを選択 …", "폴더 선택 …", "Выбрать папку …", "选择文件夹 …", "選擇資料夾 …"],
    ["Choose file …", "Elegir archivo …", "Choisir un fichier …", "Scegli file …", "Escolher ficheiro …", "ファイルを選択 …", "파일 선택 …", "Выбрать файл …", "选择文件 …", "選擇檔案 …"],
    ["Choose …", "Elegir …", "Choisir …", "Scegli …", "Escolher …", "選択 …", "선택 …", "Выбрать …", "选择 …", "選擇 …"],
    ["Save", "Guardar", "Enregistrer", "Salva", "Guardar", "保存", "저장", "Сохранить", "保存", "儲存"],
    ["Search", "Buscar", "Rechercher", "Cerca", "Pesquisar", "検索", "검색", "Найти", "搜索", "搜尋"],
    ["Search again", "Buscar de nuevo", "Rechercher à nouveau", "Cerca di nuovo", "Pesquisar novamente", "もう一度検索", "다시 검색", "Искать снова", "重新搜索", "重新搜尋"],
    ["Card name …", "Nombre de la carta …", "Nom de la carte …", "Nome della carta …", "Nome da carta …", "カード名 …", "카드 이름 …", "Название карты …", "卡牌名称 …", "卡牌名稱 …"],
    ["Tap a preview to add exactly that printing.", "Toca una vista previa para añadir exactamente esa edición.", "Touche un aperçu pour ajouter exactement cette impression.", "Tocca un'anteprima per aggiungere esattamente quella stampa.", "Toca numa pré-visualização para adicionar exatamente essa impressão.", "プレビューをタップすると、その印刷版が追加されます。", "미리보기를 탭하면 해당 인쇄본이 추가됩니다.", "Нажмите на превью, чтобы добавить именно это издание.", "点按预览即可添加该印刷版本。", "點按預覽即可新增該印刷版本。"],
    ["Added", "Añadida", "Ajoutée", "Aggiunta", "Adicionada", "追加しました", "추가됨", "Добавлено", "已添加", "已新增"],
    ["Quantity", "Cantidad", "Quantité", "Quantità", "Quantidade", "枚数", "수량", "Количество", "数量", "數量"],
    ["Delete card", "Eliminar carta", "Supprimer la carte", "Elimina carta", "Eliminar carta", "カードを削除", "카드 삭제", "Удалить карту", "删除卡牌", "刪除卡牌"],
    ["Tap the card again for zoom in highest resolution.", "Toca la carta otra vez para ampliarla en máxima resolución.", "Touche à nouveau la carte pour zoomer en pleine résolution.", "Tocca di nuovo la carta per lo zoom alla massima risoluzione.", "Toca novamente na carta para ampliar na resolução máxima.", "カードをもう一度タップすると最高解像度でズームします。", "카드를 다시 탭하면 최고 해상도로 확대됩니다.", "Нажмите на карту ещё раз для масштаба в максимальном разрешении.", "再次点按卡牌以最高分辨率缩放。", "再次點按卡牌以最高解析度縮放。"],
    // Colours (official Magic terms).
    ["White", "Blanco", "Blanc", "Bianco", "Branco", "白", "백색", "Белый", "白色", "白色"],
    ["Blue", "Azul", "Bleu", "Blu", "Azul", "青", "청색", "Синий", "蓝色", "藍色"],
    ["Red", "Rojo", "Rouge", "Rosso", "Vermelho", "赤", "적색", "Красный", "红色", "紅色"],
    ["Black", "Negro", "Noir", "Nero", "Preto", "黒", "흑색", "Чёрный", "黑色", "黑色"],
    ["Green", "Verde", "Vert", "Verde", "Verde", "緑", "녹색", "Зелёный", "绿色", "綠色"],
    ["Colourless", "Incoloro", "Incolore", "Incolore", "Incolor", "無色", "무색", "Бесцветный", "无色", "無色"],
    ["Multicolour", "Multicolor", "Multicolore", "Multicolore", "Multicolorido", "多色", "다색", "Многоцветный", "多色", "多色"],
    // Card types (official Magic terms).
    ["Creature", "Criatura", "Créature", "Creatura", "Criatura", "クリーチャー", "생물", "Существо", "生物", "生物"],
    ["Instant", "Instantáneo", "Éphémère", "Istantaneo", "Mágica Instantânea", "インスタント", "순간마법", "Мгновенное заклинание", "瞬间", "瞬間"],
    ["Sorcery", "Conjuro", "Rituel", "Stregoneria", "Feitiço", "ソーサリー", "집중마법", "Волшебство", "法术", "法術"],
    ["Artifact", "Artefacto", "Artefact", "Artefatto", "Artefato", "アーティファクト", "마법물체", "Артефакт", "神器", "神器"],
    ["Enchantment", "Encantamiento", "Enchantement", "Incantesimo", "Encantamento", "エンチャント", "부여마법", "Чары", "结界", "結界"],
    ["Planeswalker", "Planeswalker", "Planeswalker", "Planeswalker", "Planeswalker", "プレインズウォーカー", "플레인즈워커", "Мироходец", "鹏洛客", "鵬洛客"],
    ["Land", "Tierra", "Terrain", "Terra", "Terreno", "土地", "대지", "Земля", "地", "地"],
    ["Battle", "Batalla", "Bataille", "Battaglia", "Batalha", "バトル", "전투", "Битва", "战役", "戰役"],
    ["Other type", "Otro tipo", "Autre type", "Altro tipo", "Outro tipo", "その他のタイプ", "기타 유형", "Другой тип", "其他类型", "其他類型"],
    ["Unknown type", "Tipo desconocido", "Type inconnu", "Tipo sconosciuto", "Tipo desconhecido", "不明なタイプ", "알 수 없는 유형", "Неизвестный тип", "未知类型", "未知類型"],
    // Sorting.
    ["Card type", "Tipo de carta", "Type de carte", "Tipo di carta", "Tipo de carta", "カードタイプ", "카드 유형", "Тип карты", "卡牌类型", "卡牌類型"],
    ["Card type (creature, instant, sorcery …)", "Tipo de carta (criatura, instantáneo, conjuro …)", "Type de carte (créature, éphémère, rituel …)", "Tipo di carta (creatura, istantaneo, stregoneria …)", "Tipo de carta (criatura, mágica instantânea, feitiço …)", "カードタイプ（クリーチャー、インスタント、ソーサリー …）", "카드 유형 (생물, 순간마법, 집중마법 …)", "Тип карты (существо, мгновенное заклинание, волшебство …)", "卡牌类型（生物、瞬间、法术 …）", "卡牌類型（生物、瞬間、法術 …）"],
    ["Name A–Z", "Nombre A–Z", "Nom A–Z", "Nome A–Z", "Nome A–Z", "名前 A–Z", "이름 A–Z", "Имя А–Я", "名称 A–Z", "名稱 A–Z"],
    ["Price high", "Precio alto", "Prix élevé", "Prezzo alto", "Preço alto", "価格が高い順", "가격 높은 순", "Цена: сначала дорогие", "价格从高", "價格從高"],
    ["Price low", "Precio bajo", "Prix bas", "Prezzo basso", "Preço baixo", "価格が安い順", "가격 낮은 순", "Цена: сначала дешёвые", "价格从低", "價格從低"],
    ["Price high to low", "Precio de mayor a menor", "Prix décroissant", "Prezzo dal più alto al più basso", "Preço do mais alto ao mais baixo", "価格が高い順", "가격 높은 순", "Цена от высокой к низкой", "价格从高到低", "價格從高到低"],
    ["Price low to high", "Precio de menor a mayor", "Prix croissant", "Prezzo dal più basso al più alto", "Preço do mais baixo ao mais alto", "価格が安い順", "가격 낮은 순", "Цена от низкой к высокой", "价格从低到高", "價格從低到高"],
    ["Rarity", "Rareza", "Rareté", "Rarità", "Raridade", "レアリティ", "희귀도", "Редкость", "稀有度", "稀有度"],
    ["Release", "Lanzamiento", "Sortie", "Uscita", "Lançamento", "発売日", "발매일", "Дата выхода", "发行日期", "發行日期"],
    ["Release date", "Fecha de lanzamiento", "Date de sortie", "Data di uscita", "Data de lançamento", "発売日", "발매일", "Дата выхода", "发行日期", "發行日期"],
    ["Edition", "Edición", "Édition", "Edizione", "Edição", "エキスパンション", "세트", "Выпуск", "系列", "系列"],
    ["Edition / set", "Edición / set", "Édition / extension", "Edizione / set", "Edição / set", "エキスパンション", "세트", "Выпуск / сет", "系列", "系列"],
    ["Recent", "Recientes", "Récentes", "Recenti", "Recentes", "最近追加", "최근 추가", "Недавние", "最近添加", "最近新增"],
    ["Recently added", "Añadidas recientemente", "Ajoutées récemment", "Aggiunte di recente", "Adicionadas recentemente", "最近追加した順", "최근 추가 순", "Недавно добавленные", "最近添加", "最近新增"],
    ["Real card prices exist only in Euro and US Dollar (Scryfall). The other currencies honestly show – instead of an invented conversion.",
     "Los precios reales de las cartas solo existen en euros y dólares estadounidenses (Scryfall). Las demás monedas muestran honestamente – en lugar de una conversión inventada.",
     "Les prix réels des cartes n'existent qu'en euros et en dollars américains (Scryfall). Les autres devises affichent honnêtement – au lieu d'une conversion inventée.",
     "I prezzi reali delle carte esistono solo in euro e dollari USA (Scryfall). Le altre valute mostrano onestamente – invece di una conversione inventata.",
     "Os preços reais das cartas só existem em euros e dólares americanos (Scryfall). As outras moedas mostram honestamente – em vez de uma conversão inventada.",
     "カードの実際の価格はユーロと米ドル（Scryfall）だけにあります。他の通貨では、作り物の換算ではなく、正直に – と表示します。",
     "실제 카드 가격은 유로와 미국 달러(Scryfall)에만 있습니다. 다른 통화는 지어낸 환산 대신 정직하게 – 로 표시합니다.",
     "Реальные цены карт есть только в евро и долларах США (Scryfall). Другие валюты честно показывают – вместо выдуманного пересчёта.",
     "真实卡牌价格只有欧元和美元（Scryfall）。其他货币会诚实显示 –，而不是编造换算。",
     "真實卡牌價格只有歐元和美元（Scryfall）。其他貨幣會誠實顯示 –，而不是編造換算。"],
    // Google Drive / sync.
    ["Google Drive found automatically", "Google Drive encontrado automáticamente", "Google Drive trouvé automatiquement", "Google Drive trovato automaticamente", "Google Drive encontrado automaticamente", "Google Driveを自動で見つけました", "Google Drive를 자동으로 찾았습니다", "Google Drive найден автоматически", "已自动找到 Google Drive", "已自動找到 Google Drive"],
    ["Google Drive connected", "Google Drive conectado", "Google Drive connecté", "Google Drive connesso", "Google Drive ligado", "Google Driveに接続しました", "Google Drive 연결됨", "Google Drive подключён", "Google Drive 已连接", "Google Drive 已連線"],
    ["Connect Google Drive", "Conectar Google Drive", "Connecter Google Drive", "Connetti Google Drive", "Ligar o Google Drive", "Google Driveに接続", "Google Drive 연결", "Подключить Google Drive", "连接 Google Drive", "連線 Google Drive"],
    ["Loaded from Google Drive", "Cargado desde Google Drive", "Chargé depuis Google Drive", "Caricato da Google Drive", "Carregado do Google Drive", "Google Driveから読み込みました", "Google Drive에서 불러옴", "Загружено из Google Drive", "已从 Google Drive 加载", "已從 Google Drive 載入"],
    ["No magic-sammlung.json there yet", "Aún no hay magic-sammlung.json ahí", "Pas encore de magic-sammlung.json là-bas", "Nessun magic-sammlung.json lì per ora", "Ainda não há magic-sammlung.json aí", "そこにはまだ magic-sammlung.json がありません", "아직 magic-sammlung.json이 없습니다", "Там пока нет magic-sammlung.json", "那里尚无 magic-sammlung.json", "那裡尚無 magic-sammlung.json"],
    ["No magic-sammlung.json in Drive yet", "Aún no hay magic-sammlung.json en Drive", "Pas encore de magic-sammlung.json dans Drive", "Nessun magic-sammlung.json in Drive per ora", "Ainda não há magic-sammlung.json no Drive", "Driveにはまだ magic-sammlung.json がありません", "Drive에 아직 magic-sammlung.json이 없습니다", "В Drive пока нет magic-sammlung.json", "Drive 中尚无 magic-sammlung.json", "Drive 中尚無 magic-sammlung.json"],
    ["No magic-sammlung.json found in the usual Google Drive folders yet.", "Aún no se ha encontrado magic-sammlung.json en las carpetas habituales de Google Drive.", "Aucun magic-sammlung.json trouvé dans les dossiers Google Drive habituels pour l'instant.", "Nessun magic-sammlung.json trovato nelle solite cartelle di Google Drive per ora.", "Ainda não foi encontrado magic-sammlung.json nas pastas habituais do Google Drive.", "通常のGoogle Driveフォルダに magic-sammlung.json がまだ見つかりません。", "일반적인 Google Drive 폴더에서 아직 magic-sammlung.json을 찾지 못했습니다.", "В обычных папках Google Drive пока не найден magic-sammlung.json.", "在常见的 Google Drive 文件夹中尚找不到 magic-sammlung.json。", "在常見的 Google Drive 資料夾中尚找不到 magic-sammlung.json。"],
    ["Synced (Drive folder)", "Sincronizado (carpeta de Drive)", "Synchronisé (dossier Drive)", "Sincronizzato (cartella Drive)", "Sincronizado (pasta do Drive)", "同期しました（Driveフォルダ）", "동기화됨 (Drive 폴더)", "Синхронизировано (папка Drive)", "已同步（Drive 文件夹）", "已同步（Drive 資料夾）"],
    ["Synced (Google Drive)", "Sincronizado (Google Drive)", "Synchronisé (Google Drive)", "Sincronizzato (Google Drive)", "Sincronizado (Google Drive)", "同期しました（Google Drive）", "동기화됨 (Google Drive)", "Синхронизировано (Google Drive)", "已同步（Google Drive）", "已同步（Google Drive）"],
    ["Sync with Google Drive", "Sincronizar con Google Drive", "Synchroniser avec Google Drive", "Sincronizza con Google Drive", "Sincronizar com o Google Drive", "Google Driveと同期", "Google Drive와 동기화", "Синхронизация с Google Drive", "与 Google Drive 同步", "與 Google Drive 同步"],
    ["connected", "conectado", "connecté", "connesso", "ligado", "接続済み", "연결됨", "подключено", "已连接", "已連線"],
    ["not connected", "no conectado", "non connecté", "non connesso", "não ligado", "未接続", "연결 안 됨", "не подключено", "未连接", "未連線"],
    ["Connect Drive", "Conectar Drive", "Connecter Drive", "Connetti Drive", "Ligar o Drive", "Driveに接続", "Drive 연결", "Подключить Drive", "连接 Drive", "連線 Drive"],
    ["Save to Drive", "Guardar en Drive", "Enregistrer sur Drive", "Salva su Drive", "Guardar no Drive", "Driveに保存", "Drive에 저장", "Сохранить в Drive", "保存到 Drive", "儲存至 Drive"],
    ["Load from Drive", "Cargar desde Drive", "Charger depuis Drive", "Carica da Drive", "Carregar do Drive", "Driveから読み込む", "Drive에서 불러오기", "Загрузить из Drive", "从 Drive 加载", "從 Drive 載入"],
    ["Sync file:", "Archivo de sincronización:", "Fichier de synchro :", "File di sincronizzazione:", "Ficheiro de sincronização:", "同期ファイル：", "동기화 파일:", "Файл синхронизации:", "同步文件：", "同步檔案："],
    ["Advanced: manual file / own Google OAuth client", "Avanzado: archivo manual / cliente OAuth de Google propio", "Avancé : fichier manuel / client OAuth Google personnel", "Avanzate: file manuale / client OAuth Google personale", "Avançado: ficheiro manual / cliente OAuth do Google próprio", "詳細：手動ファイル／自分のGoogle OAuthクライアント", "고급: 수동 파일 / 개인 Google OAuth 클라이언트", "Дополнительно: файл вручную / свой клиент Google OAuth", "高级：手动文件 / 自己的 Google OAuth 客户端", "進階：手動檔案 / 自己的 Google OAuth 用戶端"],
    ["Connect Drive API (browser sign-in)", "Conectar la API de Drive (inicio de sesión en el navegador)", "Connecter l'API Drive (connexion via le navigateur)", "Connetti l'API Drive (accesso nel browser)", "Ligar a API do Drive (início de sessão no navegador)", "Drive APIに接続（ブラウザでサインイン）", "Drive API 연결 (브라우저 로그인)", "Подключить Drive API (вход в браузере)", "连接 Drive API（浏览器登录）", "連線 Drive API（瀏覽器登入）"],
    ["Browser sign-in opened …", "Inicio de sesión en el navegador abierto …", "Connexion via le navigateur ouverte …", "Accesso nel browser aperto …", "Início de sessão no navegador aberto …", "ブラウザのサインインを開きました …", "브라우저 로그인을 열었습니다 …", "Вход в браузере открыт …", "已打开浏览器登录 …", "已開啟瀏覽器登入 …"],
    // Long explanations.
    ["Connect Google Drive and your collection appears here. One click: the app first searches the usual Google Drive folder for magic-sammlung.json automatically; only if it finds nothing do you pick that file once.",
     "Conecta Google Drive y tu colección aparecerá aquí. Un clic: la app primero busca automáticamente magic-sammlung.json en la carpeta habitual de Google Drive; solo si no encuentra nada eliges ese archivo una vez.",
     "Connecte Google Drive et ta collection apparaît ici. Un clic : l'app cherche d'abord automatiquement magic-sammlung.json dans le dossier Google Drive habituel ; seulement si elle ne trouve rien, tu choisis ce fichier une fois.",
     "Connetti Google Drive e la tua collezione apparirà qui. Un clic: l'app cerca prima automaticamente magic-sammlung.json nella solita cartella di Google Drive; solo se non trova nulla scegli quel file una volta.",
     "Liga o Google Drive e a tua coleção aparece aqui. Um clique: a app procura primeiro automaticamente magic-sammlung.json na pasta habitual do Google Drive; só se não encontrar nada é que escolhes esse ficheiro uma vez.",
     "Google Driveに接続すると、コレクションがここに表示されます。ワンクリック：アプリはまず通常のGoogle Driveフォルダで magic-sammlung.json を自動検索し、見つからない場合だけ、そのファイルを一度選びます。",
     "Google Drive를 연결하면 컬렉션이 여기에 나타납니다. 한 번의 클릭: 앱이 먼저 일반적인 Google Drive 폴더에서 magic-sammlung.json을 자동으로 찾고, 찾지 못할 때만 그 파일을 한 번 선택합니다.",
     "Подключите Google Drive, и ваша коллекция появится здесь. Один клик: приложение сначала автоматически ищет magic-sammlung.json в обычной папке Google Drive; только если ничего не найдено, вы один раз выбираете этот файл.",
     "连接 Google Drive，你的收藏就会出现在这里。只需一次点击：应用会先在常见的 Google Drive 文件夹中自动查找 magic-sammlung.json；只有找不到时，你才需要手动选择一次该文件。",
     "連線 Google Drive，你的收藏就會出現在這裡。只需一次點按：應用程式會先在常見的 Google Drive 資料夾中自動尋找 magic-sammlung.json；只有找不到時，你才需要手動選擇一次該檔案。"],
    ["Camera scanning is not part of the Windows version. Scanning stays on your phone / in the web app; the collection then syncs here via Google Drive. Here you add cards with the gold + button.",
     "El escaneo con cámara no forma parte de la versión de Windows. Escanear queda en tu móvil / en la app web; la colección se sincroniza aquí vía Google Drive. Aquí añades cartas con el botón dorado +.",
     "Le scan par caméra ne fait pas partie de la version Windows. Le scan reste sur ton téléphone / dans l'app web ; la collection se synchronise ici via Google Drive. Ici, tu ajoutes des cartes avec le bouton doré +.",
     "La scansione con fotocamera non fa parte della versione Windows. La scansione resta sul telefono / nell'app web; la collezione si sincronizza qui tramite Google Drive. Qui aggiungi le carte con il pulsante dorato +.",
     "A digitalização por câmara não faz parte da versão Windows. Digitalizar fica no teu telemóvel / na app web; a coleção sincroniza aqui via Google Drive. Aqui adicionas cartas com o botão dourado +.",
     "カメラスキャンはWindows版には含まれていません。スキャンはスマホ／Webアプリのままで、コレクションはGoogle Drive経由でここに同期されます。ここでは金色の + ボタンでカードを追加します。",
     "카메라 스캔은 Windows 버전에 포함되어 있지 않습니다. 스캔은 휴대폰/웹 앱에 남아 있고, 컬렉션은 Google Drive를 통해 여기로 동기화됩니다. 여기에서는 금색 + 버튼으로 카드를 추가합니다.",
     "Сканирование камерой не входит в версию для Windows. Сканирование остаётся на телефоне / в веб-приложении; коллекция синхронизируется сюда через Google Drive. Здесь вы добавляете карты золотой кнопкой +.",
     "相机扫描不属于 Windows 版本。扫描仍在手机/网页应用中；收藏会通过 Google Drive 同步到这里。在这里用金色 + 按钮添加卡牌。",
     "相機掃描不屬於 Windows 版本。掃描仍在手機/網頁應用程式中；收藏會透過 Google Drive 同步到這裡。在這裡用金色 + 按鈕新增卡牌。"],
    ["Camera scanning stays on phone/web; here you add cards manually with the gold + button.",
     "El escaneo con cámara queda en el móvil/web; aquí añades cartas manualmente con el botón dorado +.",
     "Le scan par caméra reste sur le téléphone/web ; ici, tu ajoutes des cartes manuellement avec le bouton doré +.",
     "La scansione con fotocamera resta su telefono/web; qui aggiungi le carte manualmente con il pulsante dorato +.",
     "A digitalização por câmara fica no telemóvel/web; aqui adicionas cartas manualmente com o botão dourado +.",
     "カメラスキャンはスマホ／Webのままです。ここでは金色の + ボタンで手動追加します。",
     "카메라 스캔은 휴대폰/웹에 남아 있습니다. 여기에서는 금색 + 버튼으로 수동 추가합니다.",
     "Сканирование камерой остаётся на телефоне/в вебе; здесь вы добавляете карты вручную золотой кнопкой +.",
     "相机扫描仍在手机/网页端；在这里用金色 + 按钮手动添加卡牌。",
     "相機掃描仍在手機/網頁端；在這裡用金色 + 按鈕手動新增卡牌。"],
    ["Same shared file magic-sammlung.json as web/Android. One click: the app searches the usual Google Drive folder automatically; only if it finds nothing do you pick the file once.",
     "El mismo archivo compartido magic-sammlung.json que en web/Android. Un clic: la app busca automáticamente en la carpeta habitual de Google Drive; solo si no encuentra nada eliges el archivo una vez.",
     "Le même fichier partagé magic-sammlung.json que sur web/Android. Un clic : l'app cherche automatiquement dans le dossier Google Drive habituel ; seulement si elle ne trouve rien, tu choisis le fichier une fois.",
     "Lo stesso file condiviso magic-sammlung.json di web/Android. Un clic: l'app cerca automaticamente nella solita cartella di Google Drive; solo se non trova nulla scegli il file una volta.",
     "O mesmo ficheiro partilhado magic-sammlung.json da web/Android. Um clique: a app procura automaticamente na pasta habitual do Google Drive; só se não encontrar nada é que escolhes o ficheiro uma vez.",
     "Web/Androidと同じ共有ファイル magic-sammlung.json です。ワンクリック：アプリは通常のGoogle Driveフォルダを自動検索し、見つからない場合だけファイルを一度選びます。",
     "웹/Android와 같은 공유 파일 magic-sammlung.json입니다. 한 번의 클릭: 앱이 일반적인 Google Drive 폴더를 자동으로 찾고, 찾지 못할 때만 파일을 한 번 선택합니다.",
     "Тот же общий файл magic-sammlung.json, что в вебе/Android. Один клик: приложение автоматически ищет в обычной папке Google Drive; только если ничего не найдено, вы один раз выбираете файл.",
     "与网页/Android 相同的共享文件 magic-sammlung.json。只需一次点击：应用会自动在常见的 Google Drive 文件夹中查找；只有找不到时才需手动选择一次。",
     "與網頁/Android 相同的共享檔案 magic-sammlung.json。只需一次點按：應用程式會自動在常見的 Google Drive 資料夾中尋找；只有找不到時才需手動選擇一次。"],
    ["If Google Drive for Desktop is installed, pick the file magic-sammlung.json inside your Drive folder (e.g. Google Drive, Meine Ablage / My Drive) once. The app remembers it, merges your collection and never overwrites it with an empty one. If Drive for Desktop is not installed yet, install it first and sign in with your Google account, then tap \u{201c}Drive verbinden\u{201d} again — the file is then found automatically.",
     "Si Google Drive para escritorio está instalado, elige una vez el archivo magic-sammlung.json dentro de tu carpeta de Drive (p. ej. Google Drive, Meine Ablage / My Drive). La app lo recuerda, fusiona tu colección y nunca la sobrescribe con una vacía. Si Drive para escritorio aún no está instalado, instálalo primero e inicia sesión con tu cuenta de Google, y luego toca de nuevo «Drive verbinden»: el archivo se encontrará automáticamente.",
     "Si Google Drive pour ordinateur est installé, choisis une fois le fichier magic-sammlung.json dans ton dossier Drive (p. ex. Google Drive, Meine Ablage / My Drive). L'app s'en souvient, fusionne ta collection et ne l'écrase jamais avec une collection vide. Si Drive pour ordinateur n'est pas encore installé, installe-le d'abord et connecte-toi avec ton compte Google, puis touche à nouveau « Drive verbinden » : le fichier sera alors trouvé automatiquement.",
     "Se Google Drive per desktop è installato, scegli una volta il file magic-sammlung.json nella tua cartella Drive (ad es. Google Drive, Meine Ablage / My Drive). L'app lo ricorda, unisce la tua collezione e non la sovrascrive mai con una vuota. Se Drive per desktop non è ancora installato, installalo prima e accedi con il tuo account Google, poi tocca di nuovo «Drive verbinden»: il file verrà trovato automaticamente.",
     "Se o Google Drive para computador estiver instalado, escolhe uma vez o ficheiro magic-sammlung.json dentro da tua pasta do Drive (p. ex. Google Drive, Meine Ablage / My Drive). A app lembra-se, junta a tua coleção e nunca a substitui por uma vazia. Se o Drive para computador ainda não estiver instalado, instala-o primeiro e inicia sessão com a tua conta Google, depois toca novamente em «Drive verbinden» — o ficheiro será encontrado automaticamente.",
     "Google Drive for Desktopがインストールされている場合は、Driveフォルダ（例：Google Drive、Meine Ablage / My Drive）内の magic-sammlung.json を一度選んでください。アプリが覚え、コレクションを統合し、空のコレクションで上書きすることはありません。Drive for Desktopがまだの場合は、まずインストールしてGoogleアカウントでサインインし、もう一度「Drive verbinden」をタップしてください。ファイルは自動で見つかります。",
     "Google Drive for Desktop이 설치되어 있으면 Drive 폴더(예: Google Drive, Meine Ablage / My Drive) 안의 magic-sammlung.json 파일을 한 번 선택하세요. 앱이 기억하고 컬렉션을 병합하며 빈 컬렉션으로 덮어쓰지 않습니다. Drive for Desktop이 아직 없으면 먼저 설치하고 Google 계정으로 로그인한 뒤 'Drive verbinden'을 다시 탭하세요. 파일을 자동으로 찾습니다.",
     "Если Google Drive для компьютера установлен, один раз выберите файл magic-sammlung.json в вашей папке Drive (например, Google Drive, Meine Ablage / My Drive). Приложение запомнит его, объединит коллекцию и никогда не перезапишет её пустой. Если Drive для компьютера ещё не установлен, сначала установите его и войдите в свой аккаунт Google, затем снова нажмите «Drive verbinden» — файл найдётся автоматически.",
     "如果已安装 Google Drive 桌面版，请在你的 Drive 文件夹（例如 Google Drive、Meine Ablage / My Drive）中选择一次 magic-sammlung.json 文件。应用会记住它、合并你的收藏，并且永远不会用空收藏覆盖它。如果尚未安装 Drive 桌面版，请先安装并用你的 Google 账号登录，然后再次点按“Drive verbinden”——文件将被自动找到。",
     "如果已安裝 Google Drive 電腦版，請在你的 Drive 資料夾（例如 Google Drive、Meine Ablage / My Drive）中選擇一次 magic-sammlung.json 檔案。應用程式會記住它、合併你的收藏，並且永遠不會用空收藏覆寫它。如果尚未安裝 Drive 電腦版，請先安裝並用你的 Google 帳戶登入，然後再次點按「Drive verbinden」——檔案將被自動找到。"],
];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn eleven_languages_like_web() {
        assert_eq!(LANGUAGES.len(), 11);
        let names: Vec<&str> = LANGUAGES.iter().map(|(_, n)| *n).collect();
        assert_eq!(names, ["English", "Deutsch", "Español", "Français",
            "Italiano", "Português", "日本語", "한국어", "Русский",
            "简体中文", "繁體中文"]);
        for (code, _) in LANGUAGES {
            assert!(is_known(code));
            // Every language translates a core string, none falls
            // back to English by accident.
            let s = translate(code, "Settings", "Einstellungen");
            assert!(!s.is_empty());
            if code != "en" {
                assert_ne!(s, "Settings", "{code}");
            }
        }
        assert_eq!(translate("ja", "Creature", "Kreatur"), "クリーチャー");
        assert_eq!(translate("ko", "Creature", "Kreatur"), "생물");
        assert_eq!(translate("ru", "Creature", "Kreatur"), "Существо");
        assert_eq!(translate("zh-Hans", "Creature", "Kreatur"), "生物");
        assert_eq!(translate("zh-Hant", "Instant", "Spontanzauber"), "瞬間");
    }
}
