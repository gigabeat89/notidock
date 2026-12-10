# IslandNotification สำหรับ Android

Android library สำหรับแสดงการ์ดแจ้งเตือนทึบมุมมนที่ขยายจากกึ่งกลางออกซ้าย–ขวา รองรับ Android API 26 ขึ้นไป ใช้ Android SDK โดยตรง

## ใช้ในโปรเจกต์ใหม่

วาง `IslandNotification.aar` ใน `app/libs/` แล้วเพิ่มใน `app/build.gradle.kts`

```kotlin
dependencies {
    implementation(files("libs/IslandNotification.aar"))
}
```

เรียกบน main thread หลังจาก `FrameLayout` รากแสดงบนหน้าจอแล้ว

```kotlin
import local.droplet.island.IslandNotification

IslandNotification.show(
    rootFrameLayout,
    getDrawable(R.drawable.ic_sync),
    "ซิงก์เสร็จแล้ว",
    "อัปเดตข้อมูลเรียบร้อย"
)
```

ไอคอนเป็น `Drawable` ของแอป ตั้งเป็น `null` เพื่อแสดงเฉพาะข้อความได้ การ์ดหุบเองหลังประมาณ 4 วินาที การเรียกซ้ำในรากเดียวกันจะแทนการ์ดก่อนหน้า โหมดในแอปใช้ขอบบนของ `FrameLayout` ตามที่แอปจัดไว้และใช้ได้ทันทีโดยไม่ต้องขอสิทธิ์เพิ่ม

## ใช้เป็นแถบลอย

ถ้าต้องการให้การ์ดลอยทับแอปอื่น ให้แอปที่เรียกใช้ประกาศสิทธิ์นี้ใน manifest

```xml
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
```

จากนั้นให้ผู้ใช้เปิด **Display over other apps** สำหรับแอปของคุณ แล้วเรียกบน main thread

```kotlin
val shown = IslandNotification.showOverlay(
    this,
    getDrawable(R.drawable.ic_sync),
    "ซิงก์เสร็จแล้ว",
    "อัปเดตข้อมูลเรียบร้อย"
)
```

`shown` เป็น `false` เมื่อระบบขาดสิทธิ์หรือปฏิเสธหน้าต่าง การ์ดลอยแตะเพื่อปิดได้ การเรียกใหม่จะแทนการ์ดลอยก่อนหน้าจากแอปเดียวกัน

ใช้ `showStatusOverlay(context, artwork, title, message, statusIcon)` สำหรับการ์ดที่ต้องใช้ภาพด้านซ้ายขนาดใหญ่ขึ้น ข้อความชิดขวา และไอคอนขนาดเล็กหน้าข้อความบรรทัดล่าง ส่ง `null` ใน `statusIcon` ได้

โหมด **Island** ขยายออกด้านข้าง ส่วน **Notch** เลื่อนลงจากขอบบน แอปตัวอย่างใช้ปุ่ม **Style** สลับโหมดและจำค่าที่เลือกไว้ การ์ด M-Pencil ใช้โหมดเดียวกัน หากเรียกจากแอปอื่น ให้ส่ง `IslandNotification.Style.NOTCH` เป็นอาร์กิวเมนต์สุดท้ายของ `show`, `showOverlay` หรือ `showStatusOverlay` การเรียกเดิมใช้ Island

## ท่าปัดบนแถบสถานะ

กด **Status bar gestures** ใน Droplet แล้วเปิดบริการ **Droplet status bar gestures** ใน Accessibility เมื่อเปิดแล้ว ให้ปัดลงจากตรงกลางขอบบนเพื่อเปิดการ์ด Droplet จากนั้นปัดลงบนการ์ดเพื่อเปิดแผงแจ้งเตือนของระบบ ปัดขอบบนฝั่งซ้ายเพื่อเปิดแผงระบบตามเดิม แตะการ์ดหรือปัดขึ้นบนการ์ดเพื่อเลื่อนปิด โหมด Notch เริ่มเลื่อนปิดอัตโนมัติเมื่อไม่มีการสัมผัส 4 วินาที

พื้นที่รับปัดตรงกลางขอบบนกว้าง 80% ของการ์ดและไม่มีเครื่องหมายบนหน้าจอ บริการรับสัมผัสเฉพาะพื้นที่นี้กับตัวการ์ด และไม่ขอสิทธิ์อ่านเนื้อหาหน้าต่างแอปอื่น ปิดได้จากหน้า Accessibility เดิม

เมื่อปัดเปิด Droplet การ์ด **Now Playing** จะแสดงข้อมูลจากตัวเล่นของ Android พร้อมแถบเสียงห้าแท่งที่ขยับขณะเล่น แตะการ์ดเพื่อเปิดปุ่มเล่น/หยุด เพลงก่อนหน้า/ถัดไป และแถบเลื่อนตามคำสั่งที่ตัวเล่นรองรับ ในโหมด Notch การ์ดจะขยายกว้างและสูงขึ้นโดยยึดกับขอบบนจอ การ์ดจากหลายแอปจะซ้อนกัน โดยการ์ดที่กำลังเล่นอยู่ด้านบน เมื่อออกจากแอปที่กำลังเล่นสื่อ โหมด Notch จะแสดงการ์ดสั้น ๆ แล้วหุบกลับ

เปิดสิทธิ์ผ่านปุ่ม **Now Playing access** แล้วอนุญาต **Droplet Now Playing** แอปอ่าน MediaSession และตรวจแพ็กเกจ ช่องแจ้งเตือน และเวลาของการอัดหน้าจอระบบเพื่อแสดงการ์ดสถานะเสริมเมื่อเครื่องมีข้อมูลให้ การ์ดปากกาจะแสดงชั่วคราวเมื่อแปะชาร์จและหายไปเอง

## ทดลองกับ M-Pencil บน MatePad

ในแอปตัวอย่าง ให้เปิดสิทธิ์แสดงทับแอปอื่น แล้วกด **Watch M-Pencil** การ์ดจะขึ้นเมื่อแปะปากกาและแสดงเปอร์เซ็นต์แบตที่เครื่องรายงาน การเฝ้าสถานะทำงานต่อบนหน้า Home ผ่าน foreground service พร้อมรายการสถานะเงียบในแถบแจ้งเตือน กด **Stop watching M-Pencil** เพื่อหยุด หากบังคับปิดแอปหรือรีสตาร์ตเครื่อง ให้เปิดโหมดเฝ้าใหม่

บน MatePad รุ่นที่ทดสอบ ระบบจัดการแบตอาจแช่แข็ง Droplet หลังออกไปหน้า Home แม้ service ยังเปิดอยู่ ตั้ง **Launch manager → Droplet PoC → Manage manually → Run in background** และยกเว้น Droplet PoC จาก **Battery optimization** เฉพาะแอปนี้ การยกเว้นผ่าน ADB ใช้ `adb shell cmd deviceidle whitelist +local.droplet.poc` และยกเลิกได้ด้วย `adb shell cmd deviceidle whitelist -local.droplet.poc`

บน MRDI-W09 ป๊อปอัปชาร์จของ Huawei เป็นหน้าต่างจากบริการระบบ ซึ่งสามารถซ่อนได้เมื่อปิดแพ็กเกจ M-Pencil Floating Menu การติดตาม M-Pencil อยู่ในแอปตัวอย่าง ส่วน AAR ใช้แสดงการ์ดจากข้อมูลที่แอปส่งมา

## Build จากซอร์ส

ใช้ JDK 17 หรือ 21, Android SDK Platform 34 และ Build Tools 36.0.0 ตั้งค่า `JAVA_HOME` กับ `ANDROID_HOME` แล้วเรียก `./build.sh` เพื่อสร้าง `build/IslandNotification.aar` และ `build/Droplet-PoC.apk` ใช้ `./build.sh --library-only` เพื่อสร้างเฉพาะ AAR

ซอร์ส library อยู่ใน `island/` และแอปตัวอย่างอยู่ใน `src/` แอปตัวอย่างคอมไพล์จากคลาสใน AAR เดียวกับไฟล์ที่แจก
