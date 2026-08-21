package com.percy.typhoto;

import androidx.annotation.NonNull;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** 将 ML Kit 默认英文标签转换为常用中文名称，并推断初始分类。 */
public final class ObjectLabelTranslator {
    private static final Map<String, String> LABELS = new LinkedHashMap<>();

    static {
        put("television", "电视"); put("tv", "电视"); put("monitor", "显示器");
        put("computer", "电脑"); put("laptop", "笔记本电脑"); put("keyboard", "键盘");
        put("mouse", "鼠标"); put("mobile phone", "手机"); put("smartphone", "手机");
        put("camera", "相机"); put("headphones", "耳机"); put("speaker", "音箱");
        put("printer", "打印机"); put("projector", "投影仪"); put("electronic", "电子设备");
        put("machine", "机器设备"); put("equipment", "设备"); put("device", "设备");
        put("tool", "工具"); put("wrench", "扳手"); put("screwdriver", "螺丝刀");
        put("hammer", "锤子"); put("drill", "电钻"); put("pliers", "钳子");
        put("scissors", "剪刀"); put("knife", "刀具"); put("instrument", "仪器");
        put("car", "汽车"); put("truck", "卡车"); put("bus", "公交车");
        put("motorcycle", "摩托车"); put("bicycle", "自行车"); put("vehicle", "车辆");
        put("chair", "椅子"); put("table", "桌子"); put("desk", "办公桌");
        put("sofa", "沙发"); put("couch", "沙发"); put("bed", "床");
        put("cabinet", "柜子"); put("shelf", "置物架"); put("furniture", "家具");
        put("bottle", "瓶子"); put("cup", "杯子"); put("mug", "杯子");
        put("box", "箱子"); put("container", "容器"); put("bag", "包");
        put("clock", "时钟"); put("lamp", "灯具"); put("book", "书籍");
        put("pen", "笔"); put("paper", "纸张"); put("home good", "生活用品");
        put("food", "食品"); put("fruit", "水果"); put("vegetable", "蔬菜");
        put("apple", "苹果"); put("banana", "香蕉"); put("orange", "橙子");
        put("bread", "面包"); put("cake", "蛋糕"); put("beverage", "饮料");
        put("plant", "植物"); put("flower", "花卉"); put("tree", "树木");
        put("clothing", "服装"); put("fashion good", "服饰"); put("shirt", "上衣");
        put("pants", "裤子"); put("shoe", "鞋"); put("hat", "帽子");
        put("person", "人员"); put("face", "人脸"); put("animal", "动物");
        put("cat", "猫"); put("dog", "狗"); put("bird", "鸟");
        put("building", "建筑"); put("room", "房间"); put("place", "场所");
        put("door", "门"); put("window", "窗户"); put("product", "物品");
        put("material", "材料"); put("metal", "金属件"); put("wood", "木制品");
    }

    private ObjectLabelTranslator() {
    }

    @NonNull
    public static String translate(String rawLabel) {
        String clean = rawLabel == null ? "" : rawLabel.trim();
        if (clean.isEmpty()) return "未知物品";
        String lower = clean.toLowerCase(Locale.ROOT);
        String direct = LABELS.get(lower);
        if (direct != null) return direct;
        for (Map.Entry<String, String> entry : LABELS.entrySet()) {
            if (lower.contains(entry.getKey())) return entry.getValue();
        }
        return clean;
    }

    @NonNull
    public static String inferCategory(String rawLabel, String translatedName) {
        String value = ((rawLabel == null ? "" : rawLabel) + " "
                + (translatedName == null ? "" : translatedName)).toLowerCase(Locale.ROOT);
        if (contains(value, "tool", "wrench", "screwdriver", "hammer", "drill", "pliers",
                "工具", "扳手", "螺丝刀", "锤", "钻", "钳")) return "工具";
        if (contains(value, "machine", "equipment", "instrument", "机器", "设备", "仪器")) {
            return "工作设备";
        }
        if (contains(value, "television", "computer", "laptop", "phone", "camera", "monitor",
                "keyboard", "mouse", "electronic", "电视", "电脑", "手机", "相机", "显示器",
                "键盘", "鼠标", "电子")) return "电子设备";
        if (contains(value, "food", "fruit", "vegetable", "bread", "cake", "beverage",
                "食品", "水果", "蔬菜", "面包", "蛋糕", "饮料")) return "食品";
        if (contains(value, "plant", "flower", "tree", "植物", "花", "树")) return "植物";
        if (contains(value, "clothing", "fashion", "shirt", "pants", "shoe", "hat",
                "服装", "服饰", "上衣", "裤", "鞋", "帽")) return "服装";
        if (contains(value, "vehicle", "car", "truck", "bus", "motorcycle", "bicycle",
                "车辆", "汽车", "卡车", "公交", "摩托", "自行车")) return "交通工具";
        if (contains(value, "chair", "table", "desk", "sofa", "bed", "cabinet", "shelf",
                "bottle", "cup", "box", "bag", "lamp", "book", "椅", "桌", "沙发", "床",
                "柜", "架", "瓶", "杯", "箱", "包", "灯", "书")) return "生活用品";
        return "未分类";
    }

    private static boolean contains(String value, String... terms) {
        for (String term : terms) if (value.contains(term)) return true;
        return false;
    }

    private static void put(String key, String value) {
        LABELS.put(key, value);
    }
}
