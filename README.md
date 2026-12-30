# Rota (Android)

Telefonlar için reklam engelleyen, sade ve hızlı bir web tarayıcısı. Ücretsiz ve açık kaynak (GPL-3.0). Lixue tarafından geliştiriliyor.

**[Rota-Android.apk dosyasını indir](https://github.com/LixueStudio/Rota-Android/releases/latest/download/Rota-Android.apk)** · Android 8 ve üstü · Türkçe ve İngilizce

<p>
<img src="gorseller/android-1-ana.webp" width="200" alt="Yeni sekme">
<img src="gorseller/android-2-menu.webp" width="200" alt="Menü">
<img src="gorseller/android-3-guvenlik.webp" width="200" alt="Güvenlik merkezi">
<img src="gorseller/android-4-vpn.webp" width="200" alt="VPN ve bağlantı">
</p>

> **Beta.** Hatalar olabilir. Güvenliği geliştirme sırasında denendi, ama bağımsız bir kurum denetlemedi.

## Neler yapar

- Reklamları ve izleyicileri engeller, siteleri önce https ile açar
- Şifreleri ve ödeme kartlarını telefonun kendi anahtarıyla şifreli saklar, ekran kilidiyle açar
- Gizli sekme, okuma modu, gece modu, notlar, okuma listesi, sayfa ve fiyat takibi
- WireGuard ile VPN: kendi sunucunun dosyasını ya da karekodunu eklersin (Android 9 ve üstü). İçinde hazır sunucu yoktur
- Telefonun ana ekranı için arama çubuğu: yaz, konuş ya da gizli sekme aç
- Çocuk modu, odak modu, şifreli yedek, ev ağında bilgisayardaki Rota ile eşitleme

## Gizlilik

Hesap yok, analiz yok, reklam yok. Hangi hizmete ne zaman bağlandığı [gizlilik politikasında](https://lixuestudio.netlify.app/projeler/rota/gizlilik.html) tek tek yazıyor.

## Sorun bildirme

[Destek sayfası](https://lixuestudio.netlify.app/destek.html). Güvenlik açığı bulduysan herkese açık yazmak yerine oradan bildir.

## Kaynaktan derleme

Windows'ta Android Studio, Android SDK 36 ve Git Bash kuruluyken `bash tools/apk.sh debug` komutu `build/rota-debug.apk` dosyasını üretir. Dış kütüphane kullanılmaz; sayfaları telefondaki Android System WebView gösterir.

## In English

Rota is a small, free web browser for Android 8 and later with ad and tracker blocking, an encrypted password and card store, private tabs, reader view and a WireGuard VPN client (bring your own server, Android 9+). No account, no analytics. This is a beta and has not been independently audited. Licensed under GPL-3.0.

## Lisans

GPL-3.0, bkz. [LICENSE](LICENSE). `readability.js` Mozilla Readability'dir (Apache 2.0). Açılış ekranındaki harfler Barlow yazı tipindendir (SIL Open Font License 1.1). WireGuard, Jason A. Donenfeld'in tescilli markasıdır; Rota'nın WireGuard projesiyle bağı yoktur.
