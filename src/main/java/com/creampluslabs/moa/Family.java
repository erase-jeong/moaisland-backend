package com.creampluslabs.moa;

import java.time.*;
import java.util.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

public class Family {
    public int version = 1;
    public Map<String,String> profile;
    public boolean locked;
    public long spending, savings;
    public Map<String,Object> goal = Map.of("title","나만의 꿈 여행","amount",200);
    public List<Map<String,Object>> entries = new ArrayList<>(), requests = new ArrayList<>(), coupons = new ArrayList<>();
    public List<String> owned = new ArrayList<>(), equipped = new ArrayList<>(), badges = new ArrayList<>(), reflectionDays = new ArrayList<>();
    public Map<String,Boolean> settings = new HashMap<>(Map.of("reduceMotion",false,"haptics",true,"analytics",false));

    public List<Map<String,Object>> messages = new ArrayList<>(), missions = new ArrayList<>();
    public Map<String,String> seen = new HashMap<>();
    static final Set<String> STICKERS = Set.of("최고야!","조금씩 모아보자!","해냈어!","부탁해요!","고마워요!","다시 생각해 볼게요");

    void post(String sender,String kind,String body,String ref) {
        messages.add(Map.of("id",UUID.randomUUID().toString(),"at",Instant.now().toString(),
            "sender",sender,"kind",kind,"text",body,"ref",ref));
        if (messages.size()>100) messages.removeFirst();
    }

    record Action(String type, String title, Integer amount, String category, String id,
                  Boolean approve, String mood, String reason, Boolean reduceMotion, Boolean haptics, Boolean analytics) {}
    record Item(String name, int price) {}
    static final Map<String, Item> ITEMS = Map.of("hat",new Item("반짝별 모자",30),
        "flowers",new Item("캔디 꽃 화분",40),"scarf",new Item("구름 목도리",50),"tent",new Item("달빛 아지트",80));
    static void require(boolean condition) {
        if (!condition) throw new ResponseStatusException(BAD_REQUEST);
    }
    static String text(String s, int max) {
        require(s != null && !s.isBlank() && s.strip().length() <= max && !s.contains("\0"));
        return s.strip();
    }
    static Map<String,Object> find(List<Map<String,Object>> list, String id) {
        return list.stream().filter(row -> row.get("id").equals(id)).findFirst()
            .orElseThrow(() -> new ResponseStatusException(BAD_REQUEST));
    }
    void badge(String title) { if (!badges.contains(title)) badges.add(title); }
    void add(String kind, String title, int amount, Map<String,String> extra) {
        Map<String,Object> row = new HashMap<>(extra);
        row.putAll(Map.of("id",UUID.randomUUID().toString(),"kind",kind,
              "title",title,"amount",amount,"at",Instant.now().toString()));
        entries.addFirst(row);
    }
    void request(String kind, String title, int amount) {
        require(requests.stream().filter(r -> "pending".equals(r.get("status"))).count() < 10);
        requests.addFirst(Map.of("id",UUID.randomUUID().toString(),"title",title,"amount",amount,
            "kind",kind,"status","pending","at",Instant.now().toString()));
    }

    void apply(Action a, boolean parent) {
        String sender=parent?"parent":"child";
        require(a != null && a.type != null && (!locked || a.type.equals("unlock")));
        int n = a.amount == null ? 0 : a.amount;
        if (Set.of("grant","save","withdraw","spend","request","goal","addCoupon","mission").contains(a.type))
            require(n > 0 && n <= 100000);
        switch (a.type) {
            case "message" -> post(sender,"text",text(a.title,300),"");
            case "sticker" -> {
                require(a.title!=null && STICKERS.contains(a.title));
                post(sender,"sticker",a.title,"");
            }
            case "seen" -> {
                var target=find(messages,a.id);
                int previous=-1;
                for(int i=0;i<messages.size();i++) {
                    if(messages.get(i).get("id").equals(seen.get(sender))) previous=i;
                }
                if (messages.indexOf(target)>previous) seen.put(sender,a.id);
            }
            case "share" -> post(sender,"goal",goal.get("title")+" · "+savings+" / "+goal.get("amount")+" 코인","");
            case "mission" -> {
                require(missions.stream().filter(m->!"paid".equals(m.get("status"))).count()<10);
                String id=UUID.randomUUID().toString();
                missions.add(Map.of("id",id,"title",text(a.title,40),"amount",n,"status","offered"));
                post(sender,"mission",text(a.title,40),id);
            }
            case "accept","complete","retry","reward" -> {
                var m=find(missions,a.id);
                boolean accept=a.type.equals("accept"), complete=a.type.equals("complete"), pay=a.type.equals("reward");
                require(parent==(!accept&&!complete));
                require((accept?"offered":complete?"active":"waiting").equals(m.get("status")));
                m.put("status",pay?"paid":complete?"waiting":"active");
                if (pay) {
                    int value=(int)m.get("amount");
                    spending+=value;
                    add("income","미션 · "+m.get("title"),value,Map.of("note","미션 보상"));
                    badge("미션 탐험가");
                }
                post(sender,"mission",(accept?"도전할래요 · ":complete?"다 했어요 · ":pay?"보상 지급 · ":"다시 도전 · ")+m.get("title"),a.id);
            }
            case "grant" -> {
                spending += n;
                add("income",a.title == null || a.title.isBlank() ? "이번 주 용돈" : text(a.title,40),n,Map.of());
            }
            case "save" -> {
                spending -= n; savings += n;
                add("saving",goal.get("title")+"에 저축",n,Map.of());
                badge("저축의 첫걸음");
                if (savings >= ((Number)goal.get("amount")).longValue()) badge("꿈을 이뤘어요");
            }
            case "withdraw" -> {
                savings -= n; spending += n;
                add("withdraw","쓸 돈으로 옮기기",n,Map.of());
            }
            case "spend" -> {
                spending -= n;
                add("expense",text(a.title,40),n,Map.of("category",text(a.category,40)));
                badge("기록 탐험가");
            }
            case "goal" -> {
                goal = Map.of("title",text(a.title,30),"amount",n);
                add("goal","나의 새 목표 · "+goal.get("title"),0,Map.of());
                badge("계획의 씨앗");
            }
            case "request" -> request("income",text(a.title,40),n);
            case "addCoupon" -> {
                require(coupons.size()<8);
                coupons.add(Map.of("id",UUID.randomUUID().toString(),"title",text(a.title,40),"price",n));
            }
            case "requestCoupon" -> {
                var c = find(coupons,a.id);
                int price = (int)c.get("price");
                require(spending >= price);
                request("coupon",(String)c.get("title"),price);
            }
            case "review" -> {
                var r = find(requests,a.id);
                require(a.approve != null && "pending".equals(r.get("status")));
                if (a.approve) {
                    int price = (int)r.get("amount");
                    if (a.amount!=null) {
                        require("income".equals(r.get("kind")) && n>0 && n<=100000);
                        r.put("originalAmount",price);
                        price=n;
                        r.put("amount",price);
                    }
                    boolean coupon = "coupon".equals(r.get("kind"));
                    spending += coupon ? -price : price;
                    add(coupon?"expense":"income",(String)r.get("title"),price,
                        coupon?Map.of("category","가족 선택권"):Map.of("note","부모님 확인 완료"));
                }
                r.put("status",a.approve?"approved":"rejected");
            }
            case "buy" -> {
                require(a.id != null && ITEMS.containsKey(a.id) && !owned.contains(a.id));
                Item item = ITEMS.get(a.id);
                spending -= item.price;
                owned.add(a.id); equipped.add(a.id);
                add("expense",item.name,item.price,Map.of("category","꾸미기"));
                badge("기록 탐험가");
            }
            case "equip" -> {
                require(owned.contains(a.id));
                if (!equipped.remove(a.id)) equipped.add(a.id);
            }
            case "reflect" -> {
                String today = LocalDate.now(ZoneId.of("Asia/Seoul")).toString();
                require(!reflectionDays.contains(today) && a.mood != null &&
                    Set.of("뿌듯해","괜찮아","다음엔 다르게").contains(a.mood));
                reflectionDays.add(today);
                add("reflection","오늘의 마음 · "+a.mood,0,Map.of());
                badge("생각하는 새싹");
            }
            case "correct" -> {
                var e = find(entries,a.id);
                require(Set.of("income","expense").contains(e.get("kind")) &&
                    !Set.of("꾸미기","가족 선택권").contains(e.getOrDefault("category","")) &&
                    entries.stream().noneMatch(x -> a.id.equals(x.get("reference"))));
                int value = (int)e.get("amount");
                spending += "income".equals(e.get("kind")) ? -value : value;
                add(e.get("kind")+"Correction","정정 · "+e.get("title"),value,
                    Map.of("reference",a.id,"note",text(a.reason,40)));
            }
            case "settings" -> {
                if (a.haptics != null) settings.put("haptics",a.haptics);
                if (a.reduceMotion != null) settings.put("reduceMotion",a.reduceMotion);
                if (a.analytics != null) settings.put("analytics",a.analytics);
            }
            case "logout" -> locked = true;
            case "unlock" -> locked = false;
            default -> require(false);
        }
        switch (a.type) {
            case "request","requestCoupon" -> {
                var request=requests.getFirst();
                post(sender,"request",request.get("title").toString(),request.get("id").toString());
            }
            case "review" -> {
                var r=find(requests,a.id);
                post(sender,"text",r.get("title")+(a.approve?" · "+r.get("amount")+"코인 승인":" · 이번에는 보류했어요"),"");
            }
            case "grant" -> post("moa","hint",n+"코인이 도착했어! 얼마를 저축해 볼까?","save");
            case "spend" -> post("moa","hint","꼭 필요했어? 아니면 갖고 싶었어?","think");
            case "save" -> post("moa","hint",n+"코인 저축 성공! 꿈을 가족에게 보여 줄까?","share");
            default -> { }
        }
        require(spending >= 0 && savings >= 0 && spending+savings <= 9007199254740991L);
    }
}
