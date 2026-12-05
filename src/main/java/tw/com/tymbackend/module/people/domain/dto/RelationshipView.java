package tw.com.tymbackend.module.people.domain.dto;

/**
 * 某人眼中「另一個人」的關係，給人物檔案面板顯示。
 *
 * @param name     對方的主鍵（people.name），前端用它找圖片
 * @param codeName 對方代號，顯示用
 * @param kind     關係種類：手動填的 friend/rival/lover…，或推導出的 same-dept/same-army/same-faction，或 none
 * @param label    一句話描述（中文）
 * @param labelEn  一句話描述（英文，可為 null）
 * @param lust     慾望 0–100，沒有手動資料時為 0
 * @param love     愛 0–100，沒有手動資料時為 0
 * @param friendship 友誼 0–100，沒有手動資料時為 0
 * @param hatred   反感 0–100，初始為 0
 * @param source   manual（自己填的）、manual-reverse（只有對方填過）、derived（由部門／軍團／陣營推導）、none
 */
public record RelationshipView(
        String name,
        String codeName,
        String kind,
        String label,
        String labelEn,
        int lust,
        int love,
        int friendship,
        int hatred,
        String source) {
}
