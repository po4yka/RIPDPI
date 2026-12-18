const EXPLICIT_BLOCKPAGE_MESSAGES: &[&str] = &[
    "this site has been blocked",
    "this website has been blocked",
    "this page has been blocked",
    "blocked by the government",
    "blocked by your internet service provider",
    "blocked by your isp",
    "blocked by your provider",
    "blocked by your network",
];
const MAX_EXPLICIT_BLOCKPAGE_BODY: usize = 8192;
const BLOCKED_SUBJECTS_EN: &[&str] = &["site", "website", "webpage", "page", "resource", "url", "domain"];
const BLOCKED_SUBJECT_STEMS_RU: &[&str] = &["сайт", "ресурс", "страниц", "доступ"];
const LINKING_WORDS: &[&str] = &[
    "is",
    "are",
    "was",
    "has",
    "have",
    "been",
    "currently",
    "temporarily",
    "permanently",
    "был",
    "была",
    "было",
    "временно",
];
const BLOCK_VERBS: &[&str] = &[
    "blocked",
    "restricted",
    "denied",
    "censored",
    "заблокирован",
    "заблокирована",
    "заблокировано",
    "ограничен",
    "ограничена",
    "ограничено",
];

pub(crate) fn match_body_keyword(body: &[u8]) -> Option<String> {
    if body.len() > MAX_EXPLICIT_BLOCKPAGE_BODY {
        return None;
    }
    let body_lower = String::from_utf8_lossy(body).to_lowercase();
    (EXPLICIT_BLOCKPAGE_MESSAGES.iter().any(|message| body_lower.contains(message))
        || states_site_is_blocked(&body_lower))
    .then(|| "explicit_blockpage_message".to_string())
}

fn states_site_is_blocked(text: &str) -> bool {
    let words: Vec<&str> = text.split(|c: char| !c.is_alphanumeric()).filter(|word| !word.is_empty()).collect();
    words.iter().enumerate().any(|(index, word)| {
        let english = BLOCKED_SUBJECTS_EN.contains(word);
        if !english && !BLOCKED_SUBJECT_STEMS_RU.iter().any(|stem| word.starts_with(stem)) {
            return false;
        }
        let after = &words[index + 1..];
        let gap = after.iter().take(3).take_while(|word| LINKING_WORDS.contains(word)).count();
        (!english || gap > 0) && after.get(gap).is_some_and(|word| BLOCK_VERBS.contains(word))
    })
}
