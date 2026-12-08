package com.benchmark.lab;

import java.util.Locale;

/** Thí nghiệm M4.1: cùng một dòng code, hai ngôn ngữ máy. Đoán số cột trước khi chạy. */
public final class CsvLocaleLab {

    public static void main(String[] args) {
        show("Locale.ROOT", Locale.ROOT);
        show("tiếng Việt", new Locale("vi", "VN"));
    }

    private static void show(String name, Locale locale) {
        String line = String.format(locale, "%d,%.2f,%.1f", 100, 0.34, 659.5);
        System.out.println(name + ": " + line + "  -> số cột khi tách theo dấu phẩy: " + line.split(",").length);
    }
}
