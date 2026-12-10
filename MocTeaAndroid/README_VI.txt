MỘC TEA - DỰ ÁN ANDROID ĐỂ TẠO APK

Đây là mã nguồn Android Studio (ứng dụng WebView mở website Mộc Tea hiện tại).
Chưa phải file APK đã biên dịch. Máy tạo file hiện tại không có Android SDK/Gradle,
nên không thể biên dịch APK trực tiếp trong môi trường này.

CÁCH TẠO APK MIỄN PHÍ TRÊN WINDOWS:
1. Cài Android Studio: https://developer.android.com/studio
2. Giải nén MocTeaAndroid.zip.
3. Mở Android Studio > Open > chọn thư mục MocTeaAndroid.
4. Chờ Gradle Sync và cài Android SDK Platform 35 nếu Android Studio yêu cầu.
5. Chọn Build > Build Bundle(s) / APK(s) > Build APK(s).
6. Khi build thành công, chọn locate để lấy app-debug.apk.
7. Chép APK sang điện thoại Android, mở file và cho phép cài ứng dụng từ nguồn này.

Ứng dụng mở https://moctea.netlify.app/ nên cần Internet.
Đăng nhập quản trị vẫn thực hiện qua giao diện web và Supabase Auth hiện có.
Đây là bản WebView cơ bản; thông báo đẩy khi ứng dụng đóng chưa được tích hợp.

Nếu website đổi tên miền, sửa biến HOME trong MainActivity.java rồi Build lại.
