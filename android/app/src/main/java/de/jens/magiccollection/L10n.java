package de.jens.magiccollection;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.WeakHashMap;

/**
 * App language (v1.24, Jens): the whole app in English by default,
 * with a settings gear (top right, always visible) to pick another
 * language. Source texts in code/layouts are English; this layer
 * translates visible texts into the chosen language by phrase
 * replacement (longest phrase first, so concatenated status texts
 * work too). Card names and card texts are data and stay in the
 * card's language -- they are never passed through here as phrases
 * (applyTo only touches static UI texts, and the phrases are
 * specific enough not to match card names).
 *
 * Languages: English (default), Deutsch, Espanol, Francais,
 * Italiano, Portugues, Nederlands, Japanese. The choice is stored
 * in the app preferences and survives restarts.
 */
public final class L10n {
    public static final String[] CODES = {"en", "de", "es", "fr", "it", "pt", "nl", "ja"};
    public static final String[] NAMES = {
            "English", "Deutsch", "Español", "Français",
            "Italiano", "Português", "Nederlands", "日本語"};
    // Real flag mini-image before each language name (Jens, v1.24;
    // v1.25 as images, because flag emojis showed as two letters --
    // GB, DE, ... -- on Jens' POCO instead of flags) so the language
    // is recognizable even if you do not speak it.
    public static final int[] FLAG_RES = {
            R.drawable.flag_en, R.drawable.flag_de,
            R.drawable.flag_es, R.drawable.flag_fr,
            R.drawable.flag_it, R.drawable.flag_pt,
            R.drawable.flag_nl, R.drawable.flag_ja};

    // Price currency (Jens, v1.25): Euro by default, US Dollar in the
    // settings. Prices are the real Scryfall EUR/USD prices, never
    // converted or invented.
    public static final String[] CURRENCIES = {"EUR", "USD"};
    private static String currency = "EUR";

    private static String lang = "en";
    private static final WeakHashMap<View, String> ORIGINALS = new WeakHashMap<>();
    private static List<String[]> sortedRows;

    private L10n() {}

    public static void init(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(App.PREFS, Context.MODE_PRIVATE);
        String saved = p.getString("appLanguage", "en");
        lang = Arrays.asList(CODES).contains(saved) ? saved : "en";
        String savedCurrency = p.getString("currency", "EUR");
        currency = Arrays.asList(CURRENCIES).contains(savedCurrency)
                ? savedCurrency : "EUR";
    }

    public static String currency() { return currency; }

    public static boolean isUsd() { return "USD".equals(currency); }

    public static void setCurrency(Context ctx, String code) {
        if (!Arrays.asList(CURRENCIES).contains(code)) code = "EUR";
        currency = code;
        ctx.getSharedPreferences(App.PREFS, Context.MODE_PRIVATE)
                .edit().putString("currency", code).apply();
    }

    public static String lang() { return lang; }

    public static void setLang(Context ctx, String code) {
        if (!Arrays.asList(CODES).contains(code)) code = "en";
        lang = code;
        ctx.getSharedPreferences(App.PREFS, Context.MODE_PRIVATE)
                .edit().putString("appLanguage", code).apply();
    }

    private static int column() {
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(lang)) return i;
        return 0;
    }

    /** Translate one visible text from English into the app language. */
    public static String tr(String english) {
        if (english == null || "en".equals(lang)) return english;
        int col = column();
        String out = english;
        for (String[] row : rows()) {
            if (row.length > col && row[col] != null && !row[col].isEmpty()
                    && out.contains(row[0])) {
                out = out.replace(row[0], row[col]);
            }
        }
        return out;
    }

    /**
     * Translate all static TextViews under root (layout texts, dialog
     * and sheet contents). The English original is remembered per view
     * so re-applying after a language change never double-translates.
     * Dynamic texts (counts, status) go through tr() at their setter.
     */
    public static void applyTo(View root) {
        if (root == null) return;
        if (root instanceof TextView) {
            TextView tv = (TextView) root;
            String original = ORIGINALS.get(tv);
            if (original == null) {
                CharSequence text = tv.getText();
                if (text != null && text.length() > 0) {
                    original = text.toString();
                    ORIGINALS.put(tv, original);
                }
            }
            if (original != null) tv.setText(tr(original));
            CharSequence hint = tv.getHint();
            if (hint != null && hint.length() > 0) tv.setHint(tr(hint.toString()));
        }
        CharSequence desc = root.getContentDescription();
        if (desc != null && desc.length() > 0) {
            root.setContentDescription(tr(desc.toString()));
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) applyTo(group.getChildAt(i));
        }
    }

    private static List<String[]> rows() {
        if (sortedRows == null) {
            sortedRows = new ArrayList<>(Arrays.asList(TABLE));
            sortedRows.sort(Comparator.comparingInt((String[] r) -> r[0].length()).reversed());
        }
        return sortedRows;
    }

    // Columns: en, de, es, fr, it, pt, nl, ja.
    // Filled in below; phrases are matched longest-first.
    private static final String[][] TABLE = {
            {"Settings", "Einstellungen", "Ajustes", "Réglages", "Impostazioni", "Definições", "Instellingen", "設定"},
            {"Language", "Sprache", "Idioma", "Langue", "Lingua", "Idioma", "Taal", "言語"},
            {"Currency", "Währung", "Moneda", "Devise", "Valuta", "Moeda", "Valuta", "通貨"},
            {"Scroll to top", "Nach oben scrollen", "Ir arriba", "Retour en haut", "Torna su", "Voltar ao topo", "Naar boven", "一番上へ"},
            {"COLLECTION", "SAMMLUNG", "COLECCIÓN", "COLLECTION", "COLLEZIONE", "COLEÇÃO", "VERZAMELING", "コレクション"},
            {"📷  Scan", "📷  Scannen", "📷  Escanear", "📷  Scanner", "📷  Scansiona", "📷  Digitalizar", "📷  Scannen", "📷  スキャン"},
            {"Add manually", "Manuell hinzufügen", "Añadir manualmente", "Ajouter manuellement", "Aggiungi manualmente", "Adicionar manualmente", "Handmatig toevoegen", "手動で追加"},
            {"Connect\nDrive", "Drive\nverbinden", "Conectar\nDrive", "Connecter\nDrive", "Connetti\nDrive", "Ligar o\nDrive", "Drive\nverbinden", "Driveに\n接続"},
            {"Save to\nDrive", "In Drive\nspeichern", "Guardar en\nDrive", "Enregistrer\nsur Drive", "Salva su\nDrive", "Guardar no\nDrive", "Opslaan in\nDrive", "Driveに\n保存"},
            {"Load from\nDrive", "Aus Drive\nladen", "Cargar desde\nDrive", "Charger depuis\nDrive", "Carica da\nDrive", "Carregar do\nDrive", "Laden uit\nDrive", "Driveから\n読み込む"},
            {"Tap a color: 1× only this color · 2× exclude color · 3× neutral · Tap a type emblem to filter by type", "Farbe antippen: 1× nur diese Farbe · 2× Farbe ausschließen · 3× neutral · Typ-Emblem antippen filtert nach Typ", "Toca un color: 1× solo este color · 2× excluir el color · 3× neutro · Toca un emblema de tipo para filtrar por tipo", "Touche une couleur : 1× uniquement cette couleur · 2× exclure la couleur · 3× neutre · Touche un emblème de type pour filtrer par type", "Tocca un colore: 1× solo questo colore · 2× escludi il colore · 3× neutro · Tocca un emblema di tipo per filtrare per tipo", "Toca numa cor: 1× só esta cor · 2× excluir a cor · 3× neutro · Toca num emblema de tipo para filtrar por tipo", "Tik op een kleur: 1× alleen deze kleur · 2× kleur uitsluiten · 3× neutraal · Tik op een type-embleem om op type te filteren", "色をタップ：1× この色のみ · 2× この色を除外 · 3× 中立 · タイプの紋章をタップしてタイプで絞り込み"},
            {"Filter by color: White", "Nach Farbe filtern: Weiß", "Filtrar por color: Blanco", "Filtrer par couleur : Blanc", "Filtra per colore: Bianco", "Filtrar por cor: Branco", "Filteren op kleur: Wit", "色で絞り込み：白"},
            {"Filter by color: Blue", "Nach Farbe filtern: Blau", "Filtrar por color: Azul", "Filtrer par couleur : Bleu", "Filtra per colore: Blu", "Filtrar por cor: Azul", "Filteren op kleur: Blauw", "色で絞り込み：青"},
            {"Filter by color: Red", "Nach Farbe filtern: Rot", "Filtrar por color: Rojo", "Filtrer par couleur : Rouge", "Filtra per colore: Rosso", "Filtrar por cor: Vermelho", "Filteren op kleur: Rood", "色で絞り込み：赤"},
            {"Filter by color: Black", "Nach Farbe filtern: Schwarz", "Filtrar por color: Negro", "Filtrer par couleur : Noir", "Filtra per colore: Nero", "Filtrar por cor: Preto", "Filteren op kleur: Zwart", "色で絞り込み：黒"},
            {"Filter by color: Green", "Nach Farbe filtern: Grün", "Filtrar por color: Verde", "Filtrer par couleur : Vert", "Filtra per colore: Verde", "Filtrar por cor: Verde", "Filteren op kleur: Groen", "色で絞り込み：緑"},
            {"Filter by color: Colorless", "Nach Farbe filtern: Farblos", "Filtrar por color: Incoloro", "Filtrer par couleur : Incolore", "Filtra per colore: Incolore", "Filtrar por cor: Incolor", "Filteren op kleur: Kleurloos", "色で絞り込み：無色"},
            {"No cards yet.\nTap “Scan” and hold a card\nin front of the camera – it is recognized automatically.", "Noch keine Karten.\nTippe auf „Scannen“ und halte eine Karte\nvor die Kamera – sie wird automatisch erkannt.", "Aún no hay cartas.\nToca «Escanear» y mantén una carta\nfrente a la cámara: se reconoce automáticamente.", "Aucune carte pour l'instant.\nTouche « Scanner » et tiens une carte\ndevant l'appareil photo : elle est reconnue automatiquement.", "Ancora nessuna carta.\nTocca «Scansiona» e tieni una carta\ndavanti alla fotocamera: viene riconosciuta automaticamente.", "Ainda não há cartas.\nToca em «Digitalizar» e mantém uma carta\nem frente à câmara: é reconhecida automaticamente.", "Nog geen kaarten.\nTik op “Scannen” en houd een kaart\nvoor de camera – deze wordt automatisch herkend.", "まだカードがありません。\n「スキャン」をタップしてカードを\nカメラにかざすと、自動で認識されます。"},
            {"No cards for this filter.", "Keine Karten für diesen Filter.", "No hay cartas para este filtro.", "Aucune carte pour ce filtre.", "Nessuna carta per questo filtro.", "Não há cartas para este filtro.", "Geen kaarten voor dit filter.", "このフィルターに合うカードはありません。"},
            {" cards · ", " Karten · ", " cartas · ", " cartes · ", " carte · ", " cartas · ", " kaarten · ", "枚 · "},
            {" different", " verschiedene", " diferentes", " différentes", " diverse", " diferentes", " verschillende", "種類"},
            {" cards", " Karten", " cartas", " cartes", " carte", " cartas", " kaarten", "枚"},
            {" copies)", " Exemplare)", " copias)", " exemplaires)", " copie)", " cópias)", " exemplaren)", "枚)"},
            {"Sort order", "Sortierung", "Orden de clasificación", "Ordre de tri", "Ordine di ordinamento", "Ordem de ordenação", "Sorteervolgorde", "並び順"},
            {". Tap to change the sort order.", ". Tippen, um die Sortierung zu ändern.", ". Toca para cambiar el orden de clasificación.", ". Touche pour changer l'ordre de tri.", ". Tocca per cambiare l'ordine di ordinamento.", ". Toca para alterar a ordem de ordenação.", ". Tik om de sorteervolgorde te wijzigen.", "。タップして並び順を変更します。"},
            {"Current: ", "Aktuell: ", "Actual: ", "Actuel : ", "Attuale: ", "Atual: ", "Huidig: ", "現在："},
            {" (currently selected)", " (aktuell ausgewählt)", " (seleccionado actualmente)", " (actuellement sélectionné)", " (attualmente selezionato)", " (atualmente selecionado)", " (momenteel geselecteerd)", "（現在選択中）"},
            {"Newest first", "Neueste zuerst", "Más recientes primero", "Plus récentes d'abord", "Più recenti prima", "Mais recentes primeiro", "Nieuwste eerst", "新しい順"},
            {"Oldest first", "Älteste zuerst", "Más antiguas primero", "Plus anciennes d'abord", "Più vecchie prima", "Mais antigas primeiro", "Oudste eerst", "古い順"},
            {"Name A–Z", "Name A–Z", "Nombre A–Z", "Nom A–Z", "Nome A–Z", "Nome A–Z", "Naam A–Z", "名前 A–Z"},
            {"Name Z–A", "Name Z–A", "Nombre Z–A", "Nom Z–A", "Nome Z–A", "Nome Z–A", "Naam Z–A", "名前 Z–A"},
            {"Price ascending (cheapest first)", "Preis aufsteigend (günstigste zuerst)", "Precio ascendente (más baratas primero)", "Prix croissant (moins chères d'abord)", "Prezzo crescente (più economiche prima)", "Preço ascendente (mais baratas primeiro)", "Prijs oplopend (goedkoopste eerst)", "価格の安い順"},
            {"Price descending (most expensive first)", "Preis absteigend (teuerste zuerst)", "Precio descendente (más caras primero)", "Prix décroissant (plus chères d'abord)", "Prezzo decrescente (più costose prima)", "Preço descendente (mais caras primeiro)", "Prijs aflopend (duurste eerst)", "価格の高い順"},
            {"Rarity (rarest first)", "Seltenheit (seltenste zuerst)", "Rareza (más raras primero)", "Rareté (plus rares d'abord)", "Rarità (più rare prima)", "Raridade (mais raras primeiro)", "Zeldzaamheid (zeldzaamste eerst)", "レアリティ（高い順）"},
            {"Release date (newest set first)", "Erscheinungsdatum (neuestes Set zuerst)", "Fecha de lanzamiento (set más reciente primero)", "Date de sortie (extension la plus récente d'abord)", "Data di uscita (set più recente prima)", "Data de lançamento (set mais recente primeiro)", "Releasedatum (nieuwste set eerst)", "発売日（新しいセット順）"},
            {"Release date (oldest set first)", "Erscheinungsdatum (ältestes Set zuerst)", "Fecha de lanzamiento (set más antiguo primero)", "Date de sortie (extension la plus ancienne d'abord)", "Data di uscita (set più vecchio prima)", "Data de lançamento (set mais antigo primeiro)", "Releasedatum (oudste set eerst)", "発売日（古いセット順）"},
            {"Set (A–Z)", "Set (A–Z)", "Set (A–Z)", "Extension (A–Z)", "Set (A–Z)", "Set (A–Z)", "Set (A–Z)", "セット（A–Z）"},
            {"Color (White, Blue, Black, Red, Green …)", "Farbe (Weiß, Blau, Schwarz, Rot, Grün …)", "Color (Blanco, Azul, Negro, Rojo, Verde …)", "Couleur (Blanc, Bleu, Noir, Rouge, Vert …)", "Colore (Bianco, Blu, Nero, Rosso, Verde …)", "Cor (Branco, Azul, Preto, Vermelho, Verde …)", "Kleur (Wit, Blauw, Zwart, Rood, Groen …)", "色（白、青、黒、赤、緑…）"},
            {"Mana value (lowest first)", "Manawert (niedrigster zuerst)", "Valor de maná (menor primero)", "Valeur de mana (plus faible d'abord)", "Valore di mana (più basso prima)", "Valor de mana (menor primeiro)", "Manawaarde (laagste eerst)", "マナ総量（低い順）"},
            {"Count (most first)", "Anzahl (meiste zuerst)", "Cantidad (mayor primero)", "Nombre (plus grand d'abord)", "Quantità (maggiore prima)", "Quantidade (maior primeiro)", "Aantal (meeste eerst)", "枚数（多い順）"},
            {"Type (Creature, Instant, Sorcery …)", "Typ (Kreatur, Spontanzauber, Hexerei …)", "Tipo (Criatura, Instantáneo, Conjuro …)", "Type (Créature, Éphémère, Rituel …)", "Tipo (Creatura, Istantaneo, Stregoneria …)", "Tipo (Criatura, Mágica Instantânea, Feitiço …)", "Type (Creature, Instant, Sorcery …)", "タイプ（クリーチャー、インスタント、ソーサリー…）"},
            {"Card type: Creature", "Kartentyp: Kreatur", "Tipo de carta: Criatura", "Type de carte : Créature", "Tipo di carta: Creatura", "Tipo de carta: Criatura", "Kaarttype: Creature", "カードタイプ：クリーチャー"},
            {"Card type: Instant", "Kartentyp: Spontanzauber", "Tipo de carta: Instantáneo", "Type de carte : Éphémère", "Tipo di carta: Istantaneo", "Tipo de carta: Mágica Instantânea", "Kaarttype: Instant", "カードタイプ：インスタント"},
            {"Card type: Sorcery", "Kartentyp: Hexerei", "Tipo de carta: Conjuro", "Type de carte : Rituel", "Tipo di carta: Stregoneria", "Tipo de carta: Feitiço", "Kaarttype: Sorcery", "カードタイプ：ソーサリー"},
            {"Card type: Artifact", "Kartentyp: Artefakt", "Tipo de carta: Artefacto", "Type de carte : Artefact", "Tipo di carta: Artefatto", "Tipo de carta: Artefato", "Kaarttype: Artifact", "カードタイプ：アーティファクト"},
            {"Card type: Enchantment", "Kartentyp: Verzauberung", "Tipo de carta: Encantamiento", "Type de carte : Enchantement", "Tipo di carta: Incantesimo", "Tipo de carta: Encantamento", "Kaarttype: Enchantment", "カードタイプ：エンチャント"},
            {"Card type: Planeswalker", "Kartentyp: Planeswalker", "Tipo de carta: Planeswalker", "Type de carte : Planeswalker", "Tipo di carta: Planeswalker", "Tipo de carta: Planeswalker", "Kaarttype: Planeswalker", "カードタイプ：プレインズウォーカー"},
            {"Card type: Land", "Kartentyp: Land", "Tipo de carta: Tierra", "Type de carte : Terrain", "Tipo di carta: Terra", "Tipo de carta: Terreno", "Kaarttype: Land", "カードタイプ：土地"},
            {"Card type: Battle", "Kartentyp: Schlacht", "Tipo de carta: Batalla", "Type de carte : Bataille", "Tipo di carta: Battaglia", "Tipo de carta: Batalha", "Kaarttype: Battle", "カードタイプ：バトル"},
            {"Card type: Other type", "Kartentyp: Anderer Typ", "Tipo de carta: Otro tipo", "Type de carte : Autre type", "Tipo di carta: Altro tipo", "Tipo de carta: Outro tipo", "Kaarttype: Ander type", "カードタイプ：その他のタイプ"},
            {"Filter by type: Creature", "Nach Typ filtern: Kreatur", "Filtrar por tipo: Criatura", "Filtrer par type : Créature", "Filtra per tipo: Creatura", "Filtrar por tipo: Criatura", "Filter op type: Creature", "タイプで絞り込み：クリーチャー"},
            {"Filter by type: Instant", "Nach Typ filtern: Spontanzauber", "Filtrar por tipo: Instantáneo", "Filtrer par type : Éphémère", "Filtra per tipo: Istantaneo", "Filtrar por tipo: Mágica Instantânea", "Filter op type: Instant", "タイプで絞り込み：インスタント"},
            {"Filter by type: Sorcery", "Nach Typ filtern: Hexerei", "Filtrar por tipo: Conjuro", "Filtrer par type : Rituel", "Filtra per tipo: Stregoneria", "Filtrar por tipo: Feitiço", "Filter op type: Sorcery", "タイプで絞り込み：ソーサリー"},
            {"Filter by type: Artifact", "Nach Typ filtern: Artefakt", "Filtrar por tipo: Artefacto", "Filtrer par type : Artefact", "Filtra per tipo: Artefatto", "Filtrar por tipo: Artefato", "Filter op type: Artifact", "タイプで絞り込み：アーティファクト"},
            {"Filter by type: Enchantment", "Nach Typ filtern: Verzauberung", "Filtrar por tipo: Encantamiento", "Filtrer par type : Enchantement", "Filtra per tipo: Incantesimo", "Filtrar por tipo: Encantamento", "Filter op type: Enchantment", "タイプで絞り込み：エンチャント"},
            {"Filter by type: Planeswalker", "Nach Typ filtern: Planeswalker", "Filtrar por tipo: Planeswalker", "Filtrer par type : Planeswalker", "Filtra per tipo: Planeswalker", "Filtrar por tipo: Planeswalker", "Filter op type: Planeswalker", "タイプで絞り込み：プレインズウォーカー"},
            {"Filter by type: Land", "Nach Typ filtern: Land", "Filtrar por tipo: Tierra", "Filtrer par type : Terrain", "Filtra per tipo: Terra", "Filtrar por tipo: Terreno", "Filter op type: Land", "タイプで絞り込み：土地"},
            {"Filter by type: Battle", "Nach Typ filtern: Schlacht", "Filtrar por tipo: Batalla", "Filtrer par type : Bataille", "Filtra per tipo: Battaglia", "Filtrar por tipo: Batalha", "Filter op type: Battle", "タイプで絞り込み：バトル"},
            {"Filter by type: Other type", "Nach Typ filtern: Anderer Typ", "Filtrar por tipo: Otro tipo", "Filtrer par type : Autre type", "Filtra per tipo: Altro tipo", "Filtrar por tipo: Outro tipo", "Filter op type: Ander type", "タイプで絞り込み：その他のタイプ"},
            {"Newest", "Neueste", "Recientes", "Récentes", "Recenti", "Recentes", "Nieuwste", "新しい順"},
            {"Oldest", "Älteste", "Antiguas", "Anciennes", "Vecchie", "Antigas", "Oudste", "古い順"},
            {"Price ↑", "Preis ↑", "Precio ↑", "Prix ↑", "Prezzo ↑", "Preço ↑", "Prijs ↑", "価格 ↑"},
            {"Price ↓", "Preis ↓", "Precio ↓", "Prix ↓", "Prezzo ↓", "Preço ↓", "Prijs ↓", "価格 ↓"},
            {"Rarity", "Seltenheit", "Rareza", "Rareté", "Rarità", "Raridade", "Zeldzaamheid", "レアリティ"},
            {"Released ↓", "Erschienen ↓", "Lanzamiento ↓", "Sortie ↓", "Uscita ↓", "Lançamento ↓", "Release ↓", "発売 ↓"},
            {"Released ↑", "Erschienen ↑", "Lanzamiento ↑", "Sortie ↑", "Uscita ↑", "Lançamento ↑", "Release ↑", "発売 ↑"},
            {"Set A–Z", "Set A–Z", "Set A–Z", "Extension A–Z", "Set A–Z", "Set A–Z", "Set A–Z", "セット A–Z"},
            {"Mana value", "Manawert", "Valor de maná", "Valeur de mana", "Valore di mana", "Valor de mana", "Manawaarde", "マナ総量"},
            {"Count ↓", "Anzahl ↓", "Cantidad ↓", "Nombre ↓", "Quantità ↓", "Quantidade ↓", "Aantal ↓", "枚数 ↓"},
            {"Type", "Typ", "Tipo", "Type", "Tipo", "Tipo", "Type", "タイプ"},
            {"Set: ", "Set: ", "Set: ", "Extension : ", "Set: ", "Set: ", "Set: ", "セット："},
            {"Mythic Rare", "Mythisch selten", "Mítica", "Mythique", "Mitica", "Mítica", "Mythic Rare", "神話レア"},
            {"Uncommon", "Ungewöhnlich", "Infrecuente", "Peu commune", "Non comune", "Incomum", "Uncommon", "アンコモン"},
            {"Released: ", "Erschienen: ", "Lanzamiento: ", "Sortie : ", "Uscita: ", "Lançamento: ", "Release: ", "発売日："},
            {"Price: ", "Preis: ", "Precio: ", "Prix : ", "Prezzo: ", "Preço: ", "Prijs: ", "価格："},
            {"  ·  total ", "  ·  gesamt ", "  ·  total ", "  ·  total ", "  ·  totale ", "  ·  total ", "  ·  totaal ", "  ·  合計 "},
            {"Delete card", "Karte löschen", "Eliminar carta", "Supprimer la carte", "Elimina carta", "Eliminar carta", "Kaart verwijderen", "カードを削除"},
            {"Delete card?", "Karte löschen?", "¿Eliminar la carta?", "Supprimer la carte ?", "Eliminare la carta?", "Eliminar a carta?", "Kaart verwijderen?", "カードを削除しますか？"},
            {"×) will be removed from the collection.", "×) wird aus der Sammlung entfernt.", "×) se eliminará de la colección.", "×) sera retirée de la collection.", "×) verrà rimossa dalla collezione.", "×) será removida da coleção.", "×) wordt uit de verzameling verwijderd.", "×）はコレクションから削除されます。"},
            {"Delete", "Löschen", "Eliminar", "Supprimer", "Elimina", "Eliminar", "Verwijderen", "削除"},
            {"Card name, e.g. Blitzschlag or Lightning Bolt", "Kartenname, z. B. Blitzschlag oder Lightning Bolt", "Nombre de la carta, p. ej. Blitzschlag o Lightning Bolt", "Nom de la carte, p. ex. Blitzschlag ou Lightning Bolt", "Nome della carta, es. Blitzschlag o Lightning Bolt", "Nome da carta, ex. Blitzschlag ou Lightning Bolt", "Kaartnaam, bijv. Blitzschlag of Lightning Bolt", "カード名（例：Blitzschlag、Lightning Bolt）"},
            {"Enter a card name, search, then tap a preview.", "Kartenname eingeben, suchen, dann eine Vorschau antippen.", "Introduce el nombre de una carta, busca y toca una vista previa.", "Saisis un nom de carte, recherche, puis touche un aperçu.", "Inserisci il nome di una carta, cerca e tocca un'anteprima.", "Introduz o nome de uma carta, pesquisa e toca numa pré-visualização.", "Voer een kaartnaam in, zoek en tik op een voorbeeld.", "カード名を入力して検索し、プレビューをタップしてください。"},
            {"Searching …", "Suche läuft …", "Buscando …", "Recherche …", "Ricerca in corso …", "A pesquisar …", "Zoeken …", "検索中 …"},
            {"No results. Tip: try the English name.", "Keine Treffer. Tipp: den englischen Namen versuchen.", "Sin resultados. Consejo: prueba el nombre en inglés.", "Aucun résultat. Astuce : essaie le nom en anglais.", "Nessun risultato. Consiglio: prova il nome in inglese.", "Sem resultados. Dica: tenta o nome em inglês.", "Geen resultaten. Tip: probeer de Engelse naam.", "結果がありません。ヒント：英語名で試してください。"},
            {" results – tap a preview to add it:", " Treffer – Vorschau antippen, um sie hinzuzufügen:", " resultados: toca una vista previa para añadirla:", " résultats : touche un aperçu pour l'ajouter :", " risultati: tocca un'anteprima per aggiungerla:", " resultados: toca numa pré-visualização para a adicionar:", " resultaten – tik op een voorbeeld om toe te voegen:", "件の結果：プレビューをタップして追加："},
            {" added (×", " hinzugefügt (×", " añadida (×", " ajoutée (×", " aggiunta (×", " adicionada (×", " toegevoegd (×", " を追加しました（×"},
            {"The collection is still empty.", "Die Sammlung ist noch leer.", "La colección aún está vacía.", "La collection est encore vide.", "La collezione è ancora vuota.", "A coleção ainda está vazia.", "De verzameling is nog leeg.", "コレクションはまだ空です。"},
            {"Export collection", "Sammlung exportieren", "Exportar colección", "Exporter la collection", "Esporta collezione", "Exportar coleção", "Verzameling exporteren", "コレクションをエクスポート"},
            {"Text list", "Textliste", "Lista de texto", "Liste texte", "Elenco di testo", "Lista de texto", "Tekstlijst", "テキストリスト"},
            {"Export failed: ", "Export fehlgeschlagen: ", "La exportación falló: ", "Échec de l'exportation : ", "Esportazione non riuscita: ", "A exportação falhou: ", "Exporteren mislukt: ", "エクスポートに失敗しました："},
            {"MTG Collection by Jens\n", "MTG-Sammlung von Jens\n", "Colección MTG de Jens\n", "Collection MTG de Jens\n", "Collezione MTG di Jens\n", "Coleção MTG de Jens\n", "MTG-verzameling van Jens\n", "JensのMTGコレクション\n"},
            {" cards · Total value ", " Karten · Gesamtwert ", " cartas · Valor total ", " cartes · Valeur totale ", " carte · Valore totale ", " cartas · Valor total ", " kaarten · Totale waarde ", "枚 · 合計金額 "},
            {"Could not open the folder picker: ", "Ordnerauswahl konnte nicht geöffnet werden: ", "No se pudo abrir el selector de carpetas: ", "Impossible d'ouvrir le sélecteur de dossier : ", "Impossibile aprire il selettore di cartelle: ", "Não foi possível abrir o seletor de pastas: ", "Kon de mapkiezer niet openen: ", "フォルダー選択を開けませんでした："},
            {"Google Drive connected. Checking for an existing backup …", "Google Drive verbunden. Prüfe, ob eine Sicherung vorhanden ist …", "Google Drive conectado. Comprobando si hay una copia de seguridad …", "Google Drive connecté. Vérification d'une sauvegarde existante …", "Google Drive connesso. Verifica di un backup esistente …", "Google Drive ligado. A verificar se existe uma cópia de segurança …", "Google Drive verbonden. Controleren op een bestaande back-up …", "Google Driveに接続しました。既存のバックアップを確認中 …"},
            {"Connection failed: ", "Verbindung fehlgeschlagen: ", "La conexión falló: ", "Échec de la connexion : ", "Connessione non riuscita: ", "A ligação falhou: ", "Verbinding mislukt: ", "接続に失敗しました："},
            {"The existing backup could not be checked (", "Die vorhandene Sicherung konnte nicht geprüft werden (", "No se pudo comprobar la copia de seguridad existente (", "Impossible de vérifier la sauvegarde existante (", "Impossibile verificare il backup esistente (", "Não foi possível verificar a cópia de segurança existente (", "Kon de bestaande back-up niet controleren (", "既存のバックアップを確認できませんでした（"},
            {"). Nothing was overwritten; automatic backup is paused. Please tap “Connect Drive” again.", "). Nichts wurde überschrieben; die automatische Sicherung ist pausiert. Bitte erneut auf „Drive verbinden“ tippen.", "). No se sobrescribió nada; la copia automática está en pausa. Toca de nuevo «Conectar Drive».", "). Rien n'a été écrasé ; la sauvegarde automatique est en pause. Touche à nouveau « Connecter Drive ».", "). Nulla è stato sovrascritto; il backup automatico è in pausa. Tocca di nuovo «Connetti Drive».", "). Nada foi substituído; a cópia automática está em pausa. Toca novamente em «Ligar o Drive».", "). Er is niets overschreven; automatische back-up is gepauzeerd. Tik opnieuw op “Drive verbinden”.", "）。何も上書きされていません。自動バックアップは一時停止中です。もう一度「Driveに接続」をタップしてください。"},
            {"Google Drive connected and collection backed up.", "Google Drive verbunden und Sammlung gesichert.", "Google Drive conectado y colección guardada en copia de seguridad.", "Google Drive connecté et collection sauvegardée.", "Google Drive connesso e collezione salvata nel backup.", "Google Drive ligado e coleção guardada em cópia de segurança.", "Google Drive verbonden en verzameling geback-upt.", "Google Driveに接続し、コレクションをバックアップしました。"},
            {"Backup failed: ", "Sicherung fehlgeschlagen: ", "La copia de seguridad falló: ", "Échec de la sauvegarde : ", "Backup non riuscito: ", "A cópia de segurança falhou: ", "Back-up mislukt: ", "バックアップに失敗しました："},
            {"Backup found in Drive", "Sicherung in Drive gefunden", "Copia de seguridad encontrada en Drive", "Sauvegarde trouvée dans Drive", "Backup trovato in Drive", "Cópia de segurança encontrada no Drive", "Back-up gevonden in Drive", "Driveにバックアップが見つかりました"},
            {"This Drive folder already contains a backup:\n\n", "Dieser Drive-Ordner enthält bereits eine Sicherung:\n\n", "Esta carpeta de Drive ya contiene una copia de seguridad:\n\n", "Ce dossier Drive contient déjà une sauvegarde :\n\n", "Questa cartella Drive contiene già un backup:\n\n", "Esta pasta do Drive já contém uma cópia de segurança:\n\n", "Deze Drive-map bevat al een back-up:\n\n", "このDriveフォルダーにはすでにバックアップがあります：\n\n"},
            {", as of ", ", Stand ", ", a fecha de ", ", au ", ", al ", ", em ", ", per ", ", （"},
            {"\n• On this phone: ", "\n• Auf diesem Handy: ", "\n• En este teléfono: ", "\n• Sur ce téléphone : ", "\n• Su questo telefono: ", "\n• Neste telemóvel: ", "\n• Op deze telefoon: ", "）\n• このスマートフォン："},
            {", last added ", ", zuletzt hinzugefügt ", ", última añadida ", ", dernier ajout ", ", ultima aggiunta ", ", última adicionada ", ", laatst toegevoegd ", ", 最終追加 "},
            {"\n\n“Load from Drive” replaces the collection on this phone.\n", "\n\n„Aus Drive laden“ ersetzt die Sammlung auf diesem Handy.\n", "\n\n«Cargar desde Drive» reemplaza la colección de este teléfono.\n", "\n\n« Charger depuis Drive » remplace la collection de ce téléphone.\n", "\n\n«Carica da Drive» sostituisce la collezione su questo telefono.\n", "\n\n«Carregar do Drive» substitui a coleção neste telemóvel.\n", "\n\n“Laden uit Drive” vervangt de verzameling op deze telefoon.\n", "\n\n「Driveから読み込む」はこのスマートフォンのコレクションを置き換えます。\n"},
            {"“Keep phone” overwrites the backup in Drive.\n", "„Handy behalten“ überschreibt die Sicherung in Drive.\n", "«Mantener el teléfono» sobrescribe la copia de seguridad de Drive.\n", "« Garder le téléphone » écrase la sauvegarde dans Drive.\n", "«Mantieni il telefono» sovrascrive il backup in Drive.\n", "«Manter o telemóvel» substitui a cópia de segurança no Drive.\n", "“Telefoon behouden” overschrijft de back-up in Drive.\n", "「スマホを保持」はDriveのバックアップを上書きします。\n"},
            {"“Cancel” changes nothing; automatic backup stays paused until you decide (connect again or load/save manually).", "„Abbrechen“ ändert nichts; die automatische Sicherung bleibt pausiert, bis du dich entscheidest (erneut verbinden oder manuell laden/speichern).", "«Cancelar» no cambia nada; la copia automática queda en pausa hasta que decidas (volver a conectar o cargar/guardar manualmente).", "« Annuler » ne change rien ; la sauvegarde automatique reste en pause jusqu'à ta décision (reconnecter ou charger/enregistrer manuellement).", "«Annulla» non cambia nulla; il backup automatico resta in pausa finché non decidi (riconnetti oppure carica/salva manualmente).", "«Cancelar» não altera nada; a cópia automática fica em pausa até decidires (ligar novamente ou carregar/guardar manualmente).", "“Annuleren” verandert niets; automatische back-up blijft gepauzeerd tot je beslist (opnieuw verbinden of handmatig laden/opslaan).", "「キャンセル」は何も変更しません。決定するまで自動バックアップは一時停止したままです（再接続するか、手動で読み込み/保存してください）。"},
            {"Load from Drive", "Aus Drive laden", "Cargar desde Drive", "Charger depuis Drive", "Carica da Drive", "Carregar do Drive", "Laden uit Drive", "Driveから読み込む"},
            {"Keep phone", "Handy behalten", "Mantener el teléfono", "Garder le téléphone", "Mantieni il telefono", "Manter o telemóvel", "Telefoon behouden", "スマホを保持"},
            {"Collection backed up to Google Drive.", "Sammlung in Google Drive gesichert.", "Colección guardada en Google Drive.", "Collection sauvegardée dans Google Drive.", "Collezione salvata in Google Drive.", "Coleção guardada no Google Drive.", "Verzameling geback-upt naar Google Drive.", "コレクションをGoogle Driveにバックアップしました。"},
            {"Nothing changed. Automatic backup stays paused.", "Nichts geändert. Die automatische Sicherung bleibt pausiert.", "Nada ha cambiado. La copia automática sigue en pausa.", "Rien n'a changé. La sauvegarde automatique reste en pause.", "Nulla è cambiato. Il backup automatico resta in pausa.", "Nada mudou. A cópia automática continua em pausa.", "Niets veranderd. Automatische back-up blijft gepauzeerd.", "変更はありません。自動バックアップは一時停止したままです。"},
            {"unknown", "unbekannt", "desconocida", "inconnue", "sconosciuta", "desconhecida", "onbekend", "不明"},
            {"Google Drive: not connected – tap “Connect Drive” and choose a folder in your Drive (no extra account needed).", "Google Drive: nicht verbunden – auf „Drive verbinden“ tippen und einen Ordner in deinem Drive wählen (kein Extra-Konto nötig).", "Google Drive: no conectado: toca «Conectar Drive» y elige una carpeta de tu Drive (no hace falta una cuenta adicional).", "Google Drive : non connecté – touche « Connecter Drive » et choisis un dossier dans ton Drive (aucun compte supplémentaire nécessaire).", "Google Drive: non connesso – tocca «Connetti Drive» e scegli una cartella nel tuo Drive (nessun account aggiuntivo necessario).", "Google Drive: não ligado – toca em «Ligar o Drive» e escolhe uma pasta no teu Drive (não é necessária uma conta adicional).", "Google Drive: niet verbonden – tik op “Drive verbinden” en kies een map in je Drive (geen extra account nodig).", "Google Drive：未接続 – 「Driveに接続」をタップして、Drive内のフォルダーを選んでください（追加アカウントは不要です）。"},
            {"Google Drive: connected, but automatic backup is paused – the folder may already contain a backup. Tap “Connect Drive” and decide, or load/save manually. Nothing will be overwritten.", "Google Drive: verbunden, aber die automatische Sicherung ist pausiert – der Ordner enthält möglicherweise bereits eine Sicherung. Auf „Drive verbinden“ tippen und entscheiden oder manuell laden/speichern. Nichts wird überschrieben.", "Google Drive: conectado, pero la copia automática está en pausa: la carpeta puede contener ya una copia de seguridad. Toca «Conectar Drive» y decide, o carga/guarda manualmente. No se sobrescribirá nada.", "Google Drive : connecté, mais la sauvegarde automatique est en pause – le dossier contient peut-être déjà une sauvegarde. Touche « Connecter Drive » et décide, ou charge/enregistre manuellement. Rien ne sera écrasé.", "Google Drive: connesso, ma il backup automatico è in pausa – la cartella potrebbe contenere già un backup. Tocca «Connetti Drive» e decidi, oppure carica/salva manualmente. Nulla verrà sovrascritto.", "Google Drive: ligado, mas a cópia automática está em pausa – a pasta pode já conter uma cópia de segurança. Toca em «Ligar o Drive» e decide, ou carrega/guarda manualmente. Nada será substituído.", "Google Drive: verbonden, maar automatische back-up is gepauzeerd – de map bevat mogelijk al een back-up. Tik op “Drive verbinden” en beslis, of laad/sla handmatig op. Er wordt niets overschreven.", "Google Drive：接続済みですが、自動バックアップは一時停止中です。フォルダーにすでにバックアップがある可能性があります。「Driveに接続」をタップして決定するか、手動で読み込み/保存してください。何も上書きされません。"},
            {"Google Drive: connected · ", "Google Drive: verbunden · ", "Google Drive: conectado · ", "Google Drive : connecté · ", "Google Drive: connesso · ", "Google Drive: ligado · ", "Google Drive: verbonden · ", "Google Drive：接続済み · "},
            {"no backup yet", "noch keine Sicherung", "aún sin copia de seguridad", "pas encore de sauvegarde", "ancora nessun backup", "ainda sem cópia de segurança", "nog geen back-up", "バックアップはまだありません"},
            {"last backup ", "letzte Sicherung ", "última copia de seguridad ", "dernière sauvegarde ", "ultimo backup ", "última cópia de segurança ", "laatste back-up ", "最終バックアップ "},
            {" · backs up automatically after every change", " · sichert automatisch nach jeder Änderung", " · copia automática tras cada cambio", " · sauvegarde automatique après chaque modification", " · backup automatico dopo ogni modifica", " · cópia automática após cada alteração", " · back-up automatisch na elke wijziging", " · 変更のたびに自動バックアップ"},
            {"Please tap “Connect Drive” first and choose a folder in your Google Drive.", "Bitte zuerst auf „Drive verbinden“ tippen und einen Ordner in deinem Google Drive wählen.", "Toca primero «Conectar Drive» y elige una carpeta de tu Google Drive.", "Touche d'abord « Connecter Drive » et choisis un dossier dans ton Google Drive.", "Tocca prima «Connetti Drive» e scegli una cartella nel tuo Google Drive.", "Toca primeiro em «Ligar o Drive» e escolhe uma pasta no teu Google Drive.", "Tik eerst op “Drive verbinden” en kies een map in je Google Drive.", "まず「Driveに接続」をタップして、Google Drive内のフォルダーを選んでください。"},
            {"No backup file found in Drive.", "Keine Sicherungsdatei in Drive gefunden.", "No se encontró ningún archivo de copia de seguridad en Drive.", "Aucun fichier de sauvegarde trouvé dans Drive.", "Nessun file di backup trovato in Drive.", "Não foi encontrado nenhum ficheiro de cópia de segurança no Drive.", "Geen back-upbestand gevonden in Drive.", "Driveにバックアップファイルが見つかりませんでした。"},
            {"Load from Google Drive?", "Aus Google Drive laden?", "¿Cargar desde Google Drive?", "Charger depuis Google Drive ?", "Caricare da Google Drive?", "Carregar do Google Drive?", "Laden uit Google Drive?", "Google Driveから読み込みますか？"},
            {"Backup from ", "Sicherung vom ", "Copia de seguridad del ", "Sauvegarde du ", "Backup del ", "Cópia de segurança de ", "Back-up van ", "バックアップ（"},
            {" with ", " mit ", " con ", " avec ", " con ", " com ", " met ", "、"},
            {" cards.\n\n", " Karten.\n\n", " cartas.\n\n", " cartes.\n\n", " carte.\n\n", " cartas.\n\n", " kaarten.\n\n", "枚）\n\n"},
            {"Your current collection (", "Deine aktuelle Sammlung (", "Tu colección actual (", "Ta collection actuelle (", "La tua collezione attuale (", "A tua coleção atual (", "Je huidige verzameling (", "現在のコレクション（"},
            {") will be replaced by it.", ") wird dadurch ersetzt.", ") será reemplazada por ella.", ") sera remplacée par celle-ci.", ") verrà sostituita da questo backup.", ") será substituída por ela.", ") wordt erdoor vervangen.", "）はこれに置き換えられます。"},
            {"Replace", "Ersetzen", "Reemplazar", "Remplacer", "Sostituisci", "Substituir", "Vervangen", "置き換える"},
            {"Loading failed: ", "Laden fehlgeschlagen: ", "La carga falló: ", "Échec du chargement : ", "Caricamento non riuscito: ", "O carregamento falhou: ", "Laden mislukt: ", "読み込みに失敗しました："},
            {"The app crashed last time", "Die App ist letztes Mal abgestürzt", "La app se cerró inesperadamente la última vez", "L'application a planté la dernière fois", "L'app si è arrestata in modo anomalo l'ultima volta", "A app falhou da última vez", "De app is de vorige keer gecrasht", "前回アプリがクラッシュしました"},
            {"The collection could not be displayed.\nPlease take a screenshot and send it to Eule:\n", "Die Sammlung konnte nicht angezeigt werden.\nBitte mache einen Screenshot und schicke ihn an Eule:\n", "No se pudo mostrar la colección.\nHaz una captura de pantalla y envíasela a Eule:\n", "Impossible d'afficher la collection.\nPrends une capture d'écran et envoie-la à Eule :\n", "Impossibile mostrare la collezione.\nFai uno screenshot e invialo a Eule:\n", "Não foi possível mostrar a coleção.\nTira uma captura de ecrã e envia-a à Eule:\n", "De verzameling kon niet worden getoond.\nMaak een screenshot en stuur het naar Eule:\n", "コレクションを表示できませんでした。\nスクリーンショットを撮ってEuleに送ってください：\n"},
            {"Please take a screenshot of this message and send it to Eule:\n\n", "Bitte mache einen Screenshot von dieser Nachricht und schicke ihn an Eule:\n\n", "Haz una captura de pantalla de este mensaje y envíasela a Eule:\n\n", "Prends une capture d'écran de ce message et envoie-la à Eule :\n\n", "Fai uno screenshot di questo messaggio e invialo a Eule:\n\n", "Tira uma captura de ecrã desta mensagem e envia-a à Eule:\n\n", "Maak een screenshot van dit bericht en stuur het naar Eule:\n\n", "このメッセージのスクリーンショットを撮って、Euleに送ってください：\n\n"},
            {"Backup paused: the Drive folder may already contain a backup that needs to be checked first.", "Sicherung pausiert: Der Drive-Ordner enthält möglicherweise bereits eine Sicherung, die zuerst geprüft werden muss.", "Copia de seguridad en pausa: la carpeta de Drive puede contener ya una copia que primero hay que comprobar.", "Sauvegarde en pause : le dossier Drive contient peut-être déjà une sauvegarde qui doit d'abord être vérifiée.", "Backup in pausa: la cartella Drive potrebbe contenere già un backup da verificare prima.", "Cópia de segurança em pausa: a pasta do Drive pode já conter uma cópia que precisa de ser verificada primeiro.", "Back-up gepauzeerd: de Drive-map bevat mogelijk al een back-up die eerst moet worden gecontroleerd.", "バックアップは一時停止中です。Driveフォルダーに、まず確認が必要なバックアップがすでにある可能性があります。"},
            {"Google Drive is not connected.", "Google Drive ist nicht verbunden.", "Google Drive no está conectado.", "Google Drive n'est pas connecté.", "Google Drive non è connesso.", "O Google Drive não está ligado.", "Google Drive is niet verbonden.", "Google Driveに接続されていません。"},
            {"The existing backup in Drive could not be read (", "Die vorhandene Sicherung in Drive konnte nicht gelesen werden (", "No se pudo leer la copia de seguridad existente en Drive (", "Impossible de lire la sauvegarde existante dans Drive (", "Impossibile leggere il backup esistente in Drive (", "Não foi possível ler a cópia de segurança existente no Drive (", "Kon de bestaande back-up in Drive niet lezen (", "Driveの既存バックアップを読み取れませんでした（"},
            {"). Nothing was overwritten; automatic backup is paused. Please tap “Connect Drive” again and decide.", "). Nichts wurde überschrieben; die automatische Sicherung ist pausiert. Bitte erneut auf „Drive verbinden“ tippen und entscheiden.", "). No se sobrescribió nada; la copia automática está en pausa. Toca de nuevo «Conectar Drive» y decide.", "). Rien n'a été écrasé ; la sauvegarde automatique est en pause. Touche à nouveau « Connecter Drive » et décide.", "). Nulla è stato sovrascritto; il backup automatico è in pausa. Tocca di nuovo «Connetti Drive» e decidi.", "). Nada foi substituído; a cópia automática está em pausa. Toca novamente em «Ligar o Drive» e decide.", "). Er is niets overschreven; automatische back-up is gepauzeerd. Tik opnieuw op “Drive verbinden” en beslis.", "）。何も上書きされていません。自動バックアップは一時停止中です。もう一度「Driveに接続」をタップして決定してください。"},
            {"The collection on this phone is empty, but Drive contains ", "Die Sammlung auf diesem Handy ist leer, aber Drive enthält ", "La colección de este teléfono está vacía, pero Drive contiene ", "La collection de ce téléphone est vide, mais Drive contient ", "La collezione su questo telefono è vuota, ma Drive contiene ", "A coleção neste telemóvel está vazia, mas o Drive contém ", "De verzameling op deze telefoon is leeg, maar Drive bevat ", "このスマートフォンのコレクションは空ですが、Driveには"},
            {" cards. The backup was not overwritten. You can restore it with “Load from Drive”.", " Karten. Die Sicherung wurde nicht überschrieben. Du kannst sie mit „Aus Drive laden“ wiederherstellen.", " cartas. La copia de seguridad no se sobrescribió. Puedes restaurarla con «Cargar desde Drive».", " cartes. La sauvegarde n'a pas été écrasée. Tu peux la restaurer avec « Charger depuis Drive ».", " carte. Il backup non è stato sovrascritto. Puoi ripristinarlo con «Carica da Drive».", " cartas. A cópia de segurança não foi substituída. Podes restaurá-la com «Carregar do Drive».", " kaarten. De back-up is niet overschreven. Je kunt deze herstellen met “Laden uit Drive”.", "枚のカードがあります。バックアップは上書きされていません。「Driveから読み込む」で復元できます。"},
            {"The backup in Drive has changed since it was shown. Nothing was overwritten; please tap “Connect Drive” again and decide again.", "Die Sicherung in Drive hat sich seit der Anzeige geändert. Nichts wurde überschrieben; bitte erneut auf „Drive verbinden“ tippen und noch einmal entscheiden.", "La copia de seguridad de Drive ha cambiado desde que se mostró. No se sobrescribió nada; toca de nuevo «Conectar Drive» y decide otra vez.", "La sauvegarde dans Drive a changé depuis son affichage. Rien n'a été écrasé ; touche à nouveau « Connecter Drive » et décide à nouveau.", "Il backup in Drive è cambiato da quando è stato mostrato. Nulla è stato sovrascritto; tocca di nuovo «Connetti Drive» e decidi di nuovo.", "A cópia de segurança no Drive mudou desde que foi mostrada. Nada foi substituído; toca novamente em «Ligar o Drive» e decide outra vez.", "De back-up in Drive is veranderd sinds deze werd getoond. Er is niets overschreven; tik opnieuw op “Drive verbinden” en beslis opnieuw.", "Driveのバックアップは表示後に変更されています。何も上書きされていません。もう一度「Driveに接続」をタップして、再度決定してください。"},
            {"Drive contains a newer backup than the last one from this phone (possibly from another device). It was not overwritten; automatic backup is paused. Please tap “Load from Drive” or “Connect Drive” and decide.", "Drive enthält eine neuere Sicherung als die letzte von diesem Handy (möglicherweise von einem anderen Gerät). Sie wurde nicht überschrieben; die automatische Sicherung ist pausiert. Bitte auf „Aus Drive laden“ oder „Drive verbinden“ tippen und entscheiden.", "Drive contiene una copia de seguridad más reciente que la última de este teléfono (posiblemente de otro dispositivo). No se sobrescribió; la copia automática está en pausa. Toca «Cargar desde Drive» o «Conectar Drive» y decide.", "Drive contient une sauvegarde plus récente que la dernière de ce téléphone (peut-être d'un autre appareil). Elle n'a pas été écrasée ; la sauvegarde automatique est en pause. Touche « Charger depuis Drive » ou « Connecter Drive » et décide.", "Drive contiene un backup più recente dell'ultimo di questo telefono (forse di un altro dispositivo). Non è stato sovrascritto; il backup automatico è in pausa. Tocca «Carica da Drive» o «Connetti Drive» e decidi.", "O Drive contém uma cópia de segurança mais recente do que a última deste telemóvel (possivelmente de outro dispositivo). Não foi substituída; a cópia automática está em pausa. Toca em «Carregar do Drive» ou «Ligar o Drive» e decide.", "Drive bevat een nieuwere back-up dan de laatste van deze telefoon (mogelijk van een ander apparaat). Deze is niet overschreven; automatische back-up is gepauzeerd. Tik op “Laden uit Drive” of “Drive verbinden” en beslis.", "Driveには、このスマートフォンの前回分より新しいバックアップがあります（別の端末の可能性があります）。上書きされていません。自動バックアップは一時停止中です。「Driveから読み込む」または「Driveに接続」をタップして決定してください。"},
            {"The file could not be created in Drive.", "Die Datei konnte in Drive nicht erstellt werden.", "No se pudo crear el archivo en Drive.", "Impossible de créer le fichier dans Drive.", "Impossibile creare il file in Drive.", "Não foi possível criar o ficheiro no Drive.", "Kon het bestand niet aanmaken in Drive.", "Driveにファイルを作成できませんでした。"},
            {"The file in Drive could not be opened.", "Die Datei in Drive konnte nicht geöffnet werden.", "No se pudo abrir el archivo de Drive.", "Impossible d'ouvrir le fichier dans Drive.", "Impossibile aprire il file in Drive.", "Não foi possível abrir o ficheiro no Drive.", "Kon het bestand in Drive niet openen.", "Driveのファイルを開けませんでした。"},
            {"The backup file could not be read.", "Die Sicherungsdatei konnte nicht gelesen werden.", "No se pudo leer el archivo de copia de seguridad.", "Impossible de lire le fichier de sauvegarde.", "Impossibile leggere il file di backup.", "Não foi possível ler o ficheiro de cópia de segurança.", "Kon het back-upbestand niet lezen.", "バックアップファイルを読み取れませんでした。"},
            {"The backup file is damaged (no card list).", "Die Sicherungsdatei ist beschädigt (keine Kartenliste).", "El archivo de copia de seguridad está dañado (sin lista de cartas).", "Le fichier de sauvegarde est endommagé (aucune liste de cartes).", "Il file di backup è danneggiato (nessun elenco di carte).", "O ficheiro de cópia de segurança está danificado (sem lista de cartas).", "Het back-upbestand is beschadigd (geen kaartenlijst).", "バックアップファイルが破損しています（カードリストがありません）。"},
            {"Hold the card in the frame", "Halte die Karte in den Rahmen", "Mantén la carta en el marco", "Tiens la carte dans le cadre", "Tieni la carta nell'inquadratura", "Mantém a carta no enquadramento", "Houd de kaart in het kader", "カードを枠内にかざしてください"},
            {"Camera starting …", "Kamera startet …", "Iniciando la cámara …", "Démarrage de l'appareil photo …", "Avvio della fotocamera …", "A iniciar a câmara …", "Camera starten …", "カメラを起動中 …"},
            {"Diagnostics: –", "Diagnose: –", "Diagnóstico: –", "Diagnostic : –", "Diagnostica: –", "Diagnóstico: –", "Diagnose: –", "診断：–"},
            {"Recognize now (manual)", "Jetzt erkennen (manuell)", "Reconocer ahora (manual)", "Reconnaître maintenant (manuel)", "Riconosci ora (manuale)", "Reconhecer agora (manual)", "Nu herkennen (handmatig)", "今すぐ認識（手動）"},
            {"None of these – keep scanning", "Keine davon – weiter scannen", "Ninguna de estas: seguir escaneando", "Aucune de celles-ci – continuer à scanner", "Nessuna di queste – continua a scansionare", "Nenhuma destas – continuar a digitalizar", "Geen van deze – blijf scannen", "どれでもない – スキャンを続ける"},
            {"Text recognition could not start: ", "Texterkennung konnte nicht starten: ", "El reconocimiento de texto no pudo iniciarse: ", "La reconnaissance de texte n'a pas pu démarrer : ", "Il riconoscimento del testo non è potuto partire: ", "O reconhecimento de texto não pôde iniciar: ", "Tekstherkenning kon niet starten: ", "文字認識を開始できませんでした："},
            {"Recognizing now …", "Erkenne jetzt …", "Reconociendo ahora …", "Reconnaissance en cours …", "Riconoscimento in corso …", "A reconhecer agora …", "Nu herkennen …", "認識中 …"},
            {"Scanning needs camera permission. Please allow the camera in the app settings.", "Scannen braucht die Kamera-Erlaubnis. Bitte die Kamera in den App-Einstellungen erlauben.", "Escanear necesita permiso de cámara. Permite la cámara en los ajustes de la app.", "Le scan nécessite l'autorisation de l'appareil photo. Autorise l'appareil photo dans les réglages de l'application.", "La scansione richiede il permesso per la fotocamera. Consenti la fotocamera nelle impostazioni dell'app.", "Digitalizar precisa de permissão da câmara. Permite a câmara nas definições da app.", "Scannen heeft cameratoestemming nodig. Sta de camera toe in de app-instellingen.", "スキャンにはカメラの許可が必要です。アプリ設定でカメラを許可してください。"},
            {"Hold a card in the frame – recognition runs automatically.", "Halte eine Karte in den Rahmen – die Erkennung läuft automatisch.", "Mantén una carta en el marco: el reconocimiento funciona automáticamente.", "Tiens une carte dans le cadre – la reconnaissance fonctionne automatiquement.", "Tieni una carta nell'inquadratura: il riconoscimento funziona automaticamente.", "Mantém uma carta no enquadramento – o reconhecimento funciona automaticamente.", "Houd een kaart in het kader – herkenning werkt automatisch.", "カードを枠内にかざしてください。認識は自動で行われます。"},
            {"Camera could not start: ", "Kamera konnte nicht starten: ", "La cámara no pudo iniciarse: ", "L'appareil photo n'a pas pu démarrer : ", "La fotocamera non è potuta partire: ", "A câmara não pôde iniciar: ", "Camera kon niet starten: ", "カメラを起動できませんでした："},
            {"No card recognized – hold the card straight and well lit in the frame.", "Keine Karte erkannt – Karte gerade und gut beleuchtet in den Rahmen halten.", "No se reconoció ninguna carta: mantén la carta recta y bien iluminada en el marco.", "Aucune carte reconnue – tiens la carte droite et bien éclairée dans le cadre.", "Nessuna carta riconosciuta: tieni la carta dritta e ben illuminata nell'inquadratura.", "Nenhuma carta reconhecida – mantém a carta direita e bem iluminada no enquadramento.", "Geen kaart herkend – houd de kaart recht en goed belicht in het kader.", "カードを認識できませんでした。カードをまっすぐ、明るい場所で枠内にかざしてください。"},
            {"Card seen, but text not readable yet – Fill the frame as much as possible and check the light. Retrying automatically …", "Karte gesehen, aber Text noch nicht lesbar – Rahmen möglichst ausfüllen und Licht prüfen. Automatischer Neuversuch …", "Carta vista, pero el texto aún no es legible: llena el marco lo máximo posible y comprueba la luz. Reintentando automáticamente …", "Carte vue, mais texte pas encore lisible – remplis le cadre au maximum et vérifie la lumière. Nouvel essai automatique …", "Carta vista, ma testo non ancora leggibile: riempi il più possibile l'inquadratura e controlla la luce. Nuovo tentativo automatico …", "Carta vista, mas o texto ainda não é legível – preenche o enquadramento ao máximo e verifica a luz. A tentar novamente automaticamente …", "Kaart gezien, maar tekst nog niet leesbaar – vul het kader zo veel mogelijk en controleer het licht. Automatisch opnieuw proberen …", "カードは見えていますが、文字がまだ読めません。枠いっぱいに写し、明るさを確認してください。自動で再試行中 …"},
            {"Best-of attempt: ", "Best-of-Versuch: ", "Intento con lo mejor leído: ", "Essai avec la meilleure lecture : ", "Tentativo con la migliore lettura: ", "Tentativa com a melhor leitura: ", "Poging met beste lezing: ", "ベスト読み取りで試行："},
            {"Recognized: ", "Erkannt: ", "Reconocida: ", "Reconnue : ", "Riconosciuta: ", "Reconhecida: ", "Herkend: ", "認識："},
            {"Check failed (", "Prüfung fehlgeschlagen (", "La comprobación falló (", "Échec de la vérification (", "Verifica non riuscita (", "A verificação falhou (", "Controle mislukt (", "確認に失敗しました（"},
            {"Not sure yet – ", "Noch nicht sicher – ", "Aún no es seguro: ", "Pas encore sûr – ", "Non ancora sicuro: ", "Ainda não há certeza – ", "Nog niet zeker – ", "まだ確定できません – "},
            {". Retrying automatically, or “Recognize now” shows the selection …", ". Automatischer Neuversuch, oder „Jetzt erkennen“ zeigt die Auswahl …", ". Reintentando automáticamente, o «Reconocer ahora» muestra la selección …", ". Nouvel essai automatique, ou « Reconnaître maintenant » affiche la sélection …", ". Nuovo tentativo automatico, oppure «Riconosci ora» mostra la selezione …", ". A tentar novamente automaticamente, ou «Reconhecer agora» mostra a seleção …", ". Automatisch opnieuw proberen, of “Nu herkennen” toont de selectie …", "。自動で再試行します。または「今すぐ認識」で候補を表示します …"},
            {"Not sure – please tap the card. Selection shown once, no further attempts for the same reading.", "Nicht sicher – bitte die Karte antippen. Auswahl einmal gezeigt, keine weiteren Versuche für dieselbe Lesung.", "No es seguro: toca la carta. Selección mostrada una vez, sin más intentos para la misma lectura.", "Pas sûr – touche la carte. Sélection affichée une fois, aucun autre essai pour la même lecture.", "Non sicuro: tocca la carta. Selezione mostrata una volta, nessun altro tentativo per la stessa lettura.", "Sem certeza – toca na carta. Seleção mostrada uma vez, sem mais tentativas para a mesma leitura.", "Niet zeker – tik op de kaart. Selectie één keer getoond, geen verdere pogingen voor dezelfde lezing.", "確定できません。カードをタップしてください。候補は1回だけ表示され、同じ読み取りでは再試行しません。"},
            {"Not sure – which card is it?\n", "Nicht sicher – welche Karte ist es?\n", "No es seguro: ¿qué carta es?\n", "Pas sûr – quelle carte est-ce ?\n", "Non sicuro: che carta è?\n", "Sem certeza – que carta é?\n", "Niet zeker – welke kaart is het?\n", "確定できません。どのカードですか？\n"},
            {"OK – no further attempts for the same reading. Hold in a different card or tap “Recognize now”.", "OK – keine weiteren Versuche für dieselbe Lesung. Andere Karte hineinhalten oder „Jetzt erkennen“ antippen.", "Vale: sin más intentos para la misma lectura. Mantén otra carta o toca «Reconocer ahora».", "D'accord – aucun autre essai pour la même lecture. Tiens une autre carte ou touche « Reconnaître maintenant ».", "OK: nessun altro tentativo per la stessa lettura. Tieni un'altra carta o tocca «Riconosci ora».", "OK – sem mais tentativas para a mesma leitura. Mantém outra carta ou toca em «Reconhecer agora».", "Oké – geen verdere pogingen voor dezelfde lezing. Houd een andere kaart erin of tik op “Nu herkennen”.", "了解しました。同じ読み取りでは再試行しません。別のカードをかざすか、「今すぐ認識」をタップしてください。"},
            {"Adding failed (", "Hinzufügen fehlgeschlagen (", "No se pudo añadir (", "Échec de l'ajout (", "Aggiunta non riuscita (", "Não foi possível adicionar (", "Toevoegen mislukt (", "追加に失敗しました（"},
            {") – hold the card in again.", ") – Karte erneut hineinhalten.", "): mantén la carta de nuevo.", ") – tiens à nouveau la carte.", "): tieni di nuovo la carta.", ") – mantém a carta outra vez.", ") – houd de kaart opnieuw erin.", "）。カードをもう一度かざしてください。"},
            {" added – hold in the next, different card right away.", " hinzugefügt – gleich die nächste, andere Karte hineinhalten.", " añadida: mantén enseguida la siguiente carta, que sea diferente.", " ajoutée – tiens tout de suite la carte suivante, différente.", " aggiunta: tieni subito la carta successiva, diversa.", " adicionada – mantém já a carta seguinte, diferente.", " toegevoegd – houd meteen de volgende, andere kaart erin.", " を追加しました。すぐに次の別のカードをかざしてください。"},
            {"added – hold in the next, different card", "hinzugefügt – nächste, andere Karte hineinhalten", "añadida: mantén la siguiente carta, diferente", "ajoutée – tiens la carte suivante, différente", "aggiunta: tieni la carta successiva, diversa", "adicionada – mantém a carta seguinte, diferente", "toegevoegd – houd de volgende, andere kaart erin", "追加済み – 次の別のカードをかざしてください"},
            {"Same card as last – locked: “", "Gleiche Karte wie zuletzt – gesperrt: „", "La misma carta que la anterior – bloqueada: «", "Même carte que la précédente – verrouillée : « ", "Stessa carta della precedente – bloccata: «", "A mesma carta que a anterior – bloqueada: «", "Dezelfde kaart als vorige – geblokkeerd: “", "前回と同じカード – ブロック中：「"},
            {"). Hold a different card in the frame.", "). Halte eine andere Karte in den Rahmen.", "). Mantén otra carta en el marco.", "). Tiens une autre carte dans le cadre.", "). Tieni un'altra carta nell'inquadratura.", "). Mantém outra carta no enquadramento.", "). Houd een andere kaart in het kader.", "）。別のカードを枠内にかざしてください。"},
            {"). Hold in a different card.", "). Halte eine andere Karte hinein.", "). Mantén otra carta.", "). Tiens une autre carte.", "). Tieni un'altra carta.", "). Mantém outra carta.", "). Houd een andere kaart erin.", "）。別のカードをかざしてください。"},
            {" · checking for a change", " · prüfe auf Wechsel", " · comprobando si hay un cambio", " · vérification d'un changement", " · verifica di un cambio", " · a verificar uma mudança", " · controleren op verandering", " · 変更を確認中"},
            {"Lock: free", "Sperre: frei", "Bloqueo: libre", "Verrouillage : libre", "Blocco: libero", "Bloqueio: livre", "Blokkering: vrij", "ブロック：なし"},
            {"Lock: checking for a change – reading could be the same card as last", "Sperre: prüfe auf Wechsel – Lesung könnte dieselbe Karte wie zuletzt sein", "Bloqueo: comprobando si hay un cambio: la lectura podría ser la misma carta que la anterior", "Verrouillage : vérification d'un changement – la lecture pourrait être la même carte que la précédente", "Blocco: verifica di un cambio: la lettura potrebbe essere la stessa carta della precedente", "Bloqueio: a verificar uma mudança – a leitura pode ser a mesma carta que a anterior", "Blokkering: controleren op verandering – lezing kan dezelfde kaart als vorige zijn", "ブロック：変更を確認中 – 前回と同じカードの可能性があります"},
            {"Lock: reading ambiguous – checking for a change (same as last: “", "Sperre: Lesung mehrdeutig – prüfe auf Wechsel (wie zuletzt: „", "Bloqueo: lectura ambigua: comprobando si hay un cambio (como la anterior: «", "Verrouillage : lecture ambiguë – vérification d'un changement (comme la précédente : « ", "Blocco: lettura ambigua: verifica di un cambio (come la precedente: «", "Bloqueio: leitura ambígua – a verificar uma mudança (como a anterior: «", "Blokkering: lezing dubbelzinnig – controleren op verandering (zoals vorige: “", "ブロック：読み取りが曖昧 – 変更を確認中（前回と同じ：「"},
            {"Adding failed – hold the card in again", "Hinzufügen fehlgeschlagen – Karte erneut hineinhalten", "No se pudo añadir: mantén la carta de nuevo", "Échec de l'ajout – tiens à nouveau la carte", "Aggiunta non riuscita: tieni di nuovo la carta", "Não foi possível adicionar – mantém a carta outra vez", "Toevoegen mislukt – houd de kaart opnieuw erin", "追加に失敗しました。カードをもう一度かざしてください"},
            {"Selection outdated – hold the card in again", "Auswahl veraltet – Karte erneut hineinhalten", "Selección obsoleta: mantén la carta de nuevo", "Sélection obsolète – tiens à nouveau la carte", "Selezione obsoleta: tieni di nuovo la carta", "Seleção desatualizada – mantém a carta outra vez", "Selectie verouderd – houd de kaart opnieuw erin", "候補が古くなりました。カードをもう一度かざしてください"},
            {"Selection confirmed by Jens", "Auswahl von Jens bestätigt", "Selección confirmada por Jens", "Sélection confirmée par Jens", "Selezione confermata da Jens", "Seleção confirmada por Jens", "Selectie bevestigd door Jens", "Jensが候補を確認しました"},
            {"Check is stuck – retrying", "Prüfung hängt – neuer Versuch", "La comprobación está atascada: reintentando", "La vérification est bloquée – nouvel essai", "La verifica è bloccata: nuovo tentativo", "A verificação está presa – a tentar novamente", "Controle zit vast – opnieuw proberen", "確認が止まっています。再試行中"},
            {"Card changed – checking new reading", "Karte gewechselt – prüfe neue Lesung", "Carta cambiada: comprobando la nueva lectura", "Carte changée – vérification de la nouvelle lecture", "Carta cambiata: verifica della nuova lettura", "Carta mudada – a verificar a nova leitura", "Kaart gewisseld – nieuwe lezing controleren", "カードが変わりました。新しい読み取りを確認中"},
            {"waiting for card", "warte auf Karte", "esperando una carta", "en attente d'une carte", "in attesa di una carta", "à espera de uma carta", "wachten op kaart", "カード待ち"},
            {"no reading", "keine Lesung", "sin lectura", "aucune lecture", "nessuna lettura", "sem leitura", "geen lezing", "読み取りなし"},
            {"Reading not unique", "Lesung nicht eindeutig", "Lectura no única", "Lecture non unique", "Lettura non univoca", "Leitura não única", "Lezing niet uniek", "読み取りが一意ではありません"},
            {"checking ", "prüfe ", "comprobando ", "vérification de ", "verifica di ", "a verificar ", "controleren: ", "確認中："},
            {"Reading ", "Lesung ", "Lectura ", "Lecture ", "Lettura ", "Leitura ", "Lezing ", "読み取り "},
            {" – checking", " – prüfe", ": comprobando", " – vérification", ": verifica", " – a verificar", " – controleren", " – 確認中"},
            {"Text not readable (OCR found nothing)", "Text nicht lesbar (OCR hat nichts gefunden)", "Texto no legible (el OCR no encontró nada)", "Texte illisible (l'OCR n'a rien trouvé)", "Testo non leggibile (l'OCR non ha trovato nulla)", "Texto ilegível (o OCR não encontrou nada)", "Tekst niet leesbaar (OCR vond niets)", "文字が読めません（OCRで何も検出されませんでした）"},
            {" – selection shown once, no further attempts for the same reading. Tap an edition or hold in a different card.", " – Auswahl einmal gezeigt, keine weiteren Versuche für dieselbe Lesung. Edition antippen oder andere Karte hineinhalten.", ": selección mostrada una vez, sin más intentos para la misma lectura. Toca una edición o mantén otra carta.", " – sélection affichée une fois, aucun autre essai pour la même lecture. Touche une édition ou tiens une autre carte.", ": selezione mostrata una volta, nessun altro tentativo per la stessa lettura. Tocca un'edizione o tieni un'altra carta.", " – seleção mostrada uma vez, sem mais tentativas para a mesma leitura. Toca numa edição ou mantém outra carta.", " – selectie één keer getoond, geen verdere pogingen voor dezelfde lezing. Tik op een editie of houd een andere kaart erin.", " – 候補は1回だけ表示され、同じ読み取りでは再試行しません。エディションをタップするか、別のカードをかざしてください。"},
            {" – no further attempts for the same reading. Hold the card differently, use a different card, or tap “Recognize now”.", " – keine weiteren Versuche für dieselbe Lesung. Karte anders halten, andere Karte nehmen oder „Jetzt erkennen“ antippen.", ": sin más intentos para la misma lectura. Mantén la carta de otra forma, usa otra carta o toca «Reconocer ahora».", " – aucun autre essai pour la même lecture. Tiens la carte autrement, utilise une autre carte ou touche « Reconnaître maintenant ».", ": nessun altro tentativo per la stessa lettura. Tieni la carta in modo diverso, usa un'altra carta o tocca «Riconosci ora».", " – sem mais tentativas para a mesma leitura. Mantém a carta de outra forma, usa outra carta ou toca em «Reconhecer agora».", " – geen verdere pogingen voor dezelfde lezing. Houd de kaart anders vast, gebruik een andere kaart of tik op “Nu herkennen”.", " – 同じ読み取りでは再試行しません。カードの持ち方を変えるか、別のカードを使うか、「今すぐ認識」をタップしてください。"},
            {" – attempt limit reached, no further attempts for the same reading. Tap an edition, use a different card, or “Recognize now”.", " – Versuchsgrenze erreicht, keine weiteren Versuche für dieselbe Lesung. Edition antippen, andere Karte nehmen oder „Jetzt erkennen“.", ": límite de intentos alcanzado, sin más intentos para la misma lectura. Toca una edición, usa otra carta o «Reconocer ahora».", " – limite d'essais atteint, aucun autre essai pour la même lecture. Touche une édition, utilise une autre carte ou « Reconnaître maintenant ».", ": limite di tentativi raggiunto, nessun altro tentativo per la stessa lettura. Tocca un'edizione, usa un'altra carta o «Riconosci ora».", " – limite de tentativas atingido, sem mais tentativas para a mesma leitura. Toca numa edição, usa outra carta ou «Reconhecer agora».", " – pogingenlimiet bereikt, geen verdere pogingen voor dezelfde lezing. Tik op een editie, gebruik een andere kaart of “Nu herkennen”.", " – 試行回数の上限に達しました。同じ読み取りでは再試行しません。エディションをタップするか、別のカードを使うか、「今すぐ認識」を使ってください。"},
            {"Diagnostics: Frame yes", "Diagnose: Rahmen ja", "Diagnóstico: marco sí", "Diagnostic : cadre oui", "Diagnostica: inquadratura sì", "Diagnóstico: enquadramento sim", "Diagnose: kader ja", "診断：枠内あり"},
            {"Diagnostics: Frame no", "Diagnose: Rahmen nein", "Diagnóstico: marco no", "Diagnostic : cadre non", "Diagnostica: inquadratura no", "Diagnóstico: enquadramento não", "Diagnose: kader nee", "診断：枠内なし"},
            {" · Motion ", " · Bewegung ", " · Movimiento ", " · Mouvement ", " · Movimento ", " · Movimento ", " · Beweging ", " · 動き "},
            {" · Sharpness ", " · Schärfe ", " · Nitidez ", " · Netteté ", " · Nitidezza ", " · Nitidez ", " · Scherpte ", " · 鮮明さ "},
            {" · Attempts ", " · Versuche ", " · Intentos ", " · Essais ", " · Tentativi ", " · Tentativas ", " · Pogingen ", " · 試行 "},
            {" (total ", " (gesamt ", " (total ", " (total ", " (totale ", " (total ", " (totaal ", "（合計 "},
            {" · Settled (same reading)", " · Abgeschlossen (gleiche Lesung)", " · Cerrado (misma lectura)", " · Terminé (même lecture)", " · Chiuso (stessa lettura)", " · Concluído (mesma leitura)", " · Afgerond (dezelfde lezing)", " · 確定（同じ読み取り）"},
            {" · Add reason: ", " · Grund für das Hinzufügen: ", " · Motivo de la adición: ", " · Raison de l'ajout : ", " · Motivo dell'aggiunta: ", " · Motivo da adição: ", " · Reden voor toevoegen: ", " · 追加理由："},
            {"several editions match ", "mehrere Editionen passen zu ", "varias ediciones coinciden con ", "plusieurs éditions correspondent à ", "diverse edizioni corrispondono a ", "várias edições correspondem a ", "meerdere edities passen bij ", "複数のエディションが一致："},
            {" – selection needed", " – Auswahl nötig", ": se necesita una selección", " – sélection nécessaire", ": selezione necessaria", " – seleção necessária", " – selectie nodig", " – 候補の選択が必要です"},
            {"Name certain", "Name sicher", "Nombre seguro", "Nom certain", "Nome certo", "Nome certo", "Naam zeker", "名前は確実"},
            {"Name similar", "Name ähnlich", "Nombre parecido", "Nom similaire", "Nome simile", "Nome semelhante", "Naam vergelijkbaar", "名前が類似"},
            {", edition not unique (", ", Edition nicht eindeutig (", ", edición no única (", ", édition non unique (", ", edizione non univoca (", ", edição não única (", ", editie niet uniek (", "、エディションが一意ではありません（"},
            {"Edition ", "Edition ", "Edición ", "Édition ", "Edizione ", "Edição ", "Editie ", "エディション "},
            {" is “", " ist „", " es «", " est « ", " è «", " é «", " is “", "は「"},
            {"”, name does not match it", "“, der Name passt nicht dazu", "», el nombre no coincide", " », le nom ne correspond pas", "», il nome non corrisponde", "», o nome não corresponde", "”, de naam past er niet bij", "」で、名前が一致しません"},
            {"not read with certainty yet (", "noch nicht sicher gelesen (", "aún no se ha leído con seguridad (", "pas encore lu avec certitude (", "non ancora letto con certezza (", "ainda não foi lido com certeza (", "nog niet zeker gelezen (", "まだ確実には読めていません（"},
            {", read ", ", gelesen ", ", leído ", ", lu ", ", letto ", ", lido ", ", gelezen ", "、読み取り "},
            {"Edition+Name ", "Edition+Name ", "Edición+Nombre ", "Édition+Nom ", "Edizione+Nome ", "Edição+Nome ", "Editie+Naam ", "エディション+名前 "},
            {"× read", "× gelesen", "× leído", "× lu", "× letto", "× lido", "× gelezen", "回読み取り"},
            {"Edition+Name read exactly, name ", "Edition+Name exakt gelesen, Name ", "Edición+Nombre leídos exactamente, nombre ", "Édition+Nom lus exactement, nom ", "Edizione+Nome letti esattamente, nome ", "Edição+Nome lidos exatamente, nome ", "Editie+Naam exact gelezen, naam ", "エディション+名前を正確に読み取り、名前 "},
            {"× confirmed", "× bestätigt", "× confirmado", "× confirmé", "× confermato", "× confirmado", "× bevestigd", "回確認"},
            {", dominant reading", ", dominierende Lesung", ", lectura dominante", ", lecture dominante", ", lettura dominante", ", leitura dominante", ", dominante lezing", "、優勢な読み取り"},
            {", number corrected (", ", Nummer korrigiert (", ", número corregido (", ", numéro corrigé (", ", numero corretto (", ", número corrigido (", ", nummer gecorrigeerd (", "、番号を修正（"},
            {", set corrected (", ", Set korrigiert (", ", set corregido (", ", extension corrigée (", ", set corretto (", ", set corrigido (", ", set gecorrigeerd (", "、セットを修正（"},
            {" unique", " eindeutig", " único", " unique", " univoco", " único", " uniek", " 一意"},
            {" + artwork distance ", " + Artwork-Abstand ", " + distancia de ilustración ", " + distance d'illustration ", " + distanza dell'illustrazione ", " + distância da ilustração ", " + artwork-afstand ", " + アートワーク距離 "},
            {", number misread (", ", Nummer falsch gelesen (", ", número mal leído (", ", numéro mal lu (", ", numero letto male (", ", número mal lido (", ", nummer verkeerd gelezen (", "、番号の読み違い（"},
            {", set misread (", ", Set falsch gelesen (", ", set mal leído (", ", extension mal lue (", ", set letto male (", ", set mal lido (", ", set verkeerd gelezen (", "、セットの読み違い（"},
            {"Name exact + ", "Name exakt + ", "Nombre exacto + ", "Nom exact + ", "Nome esatto + ", "Nome exato + ", "Naam exact + ", "名前が正確 + "},
            {" artwork distance ", " Artwork-Abstand ", " distancia de ilustración ", " distance d'illustration ", " distanza dell'illustrazione ", " distância da ilustração ", " artwork-afstand ", " アートワーク距離 "},
            {") + ", ") + ", ") + ", ") + ", ") + ", ") + ", ") + ", "）+ "},
            {"Collection loaded from Google Drive", "Sammlung aus Google Drive geladen", "Colección cargada desde Google Drive", "Collection chargée depuis Google Drive", "Collezione caricata da Google Drive", "Coleção carregada do Google Drive", "Verzameling geladen uit Google Drive", "Google Driveからコレクションを読み込みました"},
    };
}
