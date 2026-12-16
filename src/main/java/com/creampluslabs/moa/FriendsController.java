package com.creampluslabs.moa;

import jakarta.servlet.http.HttpServletResponse;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static com.creampluslabs.moa.FamilyController.digest;

/** A room is a pair of families, each representing one child. No public discovery. */
@RestController
@RequestMapping(value="/api/family/friends",headers="X-Moa=1")
@Transactional
public class FriendsController {
    private final JdbcClient db;
    public FriendsController(JdbcClient db) { this.db=db; }

    record Actor(UUID id, boolean parent) {}
    record Code(String code) {}
    record Decision(String action, Long messageId) {}
    record Draft(UUID nonce, String text, boolean sticker) {}
    record Message(long id, boolean mine, String text, boolean sticker, Instant at, boolean read) {}
    record Contact(UUID id, String alias, String status, boolean approved,
                   int unread, String preview, Instant at, String alert) {}
    record Directory(String alias, List<Contact> contacts) {}
    record Room(UUID id,UUID owner,UUID guest,boolean accepted,boolean ownerOk,boolean guestOk,
                boolean blocked,long ownerRead,long guestRead) {
        boolean active() { return accepted && ownerOk && guestOk && !blocked; }
        boolean owner(Actor a) { return owner.equals(a.id); }
        UUID peer(Actor a) { return owner(a)?guest:owner; }
        boolean approved(Actor a) { return owner(a)?ownerOk:guestOk; }
        void requireActive() { if (!active()) throw new ResponseStatusException(FORBIDDEN); }
    }

    @ModelAttribute(value="actor",binding=false)
    Actor actor(@CookieValue(name="moa_device",defaultValue="") String device,
          @RequestHeader(name="X-Moa-Parent",defaultValue="") String parent, HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        String key=digest(device);
        Actor a=db.sql("""
            SELECT family_id,device_hash=? AND parent_hash=? AND parent_until>now()
            FROM family_accounts WHERE (device_hash=? OR child_hash=?) AND state->>'locked'='false'
            """).param(key).param(digest(parent)).param(key).param(key)
            .query((rs,n)->new Actor(rs.getObject(1,UUID.class),rs.getBoolean(2)))
            .optional().orElseThrow(()->new ResponseStatusException(UNAUTHORIZED));
        if (!parent.isEmpty()&&!a.parent) throw new ResponseStatusException(FORBIDDEN);
        return a;
    }
    private static void child(Actor a) {
        if (a.parent) throw new ResponseStatusException(FORBIDDEN);
    }
    private static void parent(Actor a) {
        if (!a.parent) throw new ResponseStatusException(FORBIDDEN);
    }
    private static String alias(UUID id) {
        String hex=digest("friend/"+id);
        String[] colors={"보라","하늘","초록","노랑","분홍","파랑","주황","민트"};
        String[] animals={"토끼","다람쥐","여우","펭귄","물개","판다","고래","수달"};
        return colors[Character.digit(hex.charAt(0),16)%8]+animals[Character.digit(hex.charAt(1),16)%8]
            +" "+hex.substring(2,6).toUpperCase(Locale.ROOT);
    }
    private static Room map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Room(rs.getObject("id",UUID.class),rs.getObject("owner_id",UUID.class),
            rs.getObject("guest_id",UUID.class),rs.getBoolean("accepted"),rs.getBoolean("owner_ok"),
            rs.getBoolean("guest_ok"),rs.getBoolean("blocked"),rs.getLong("owner_read"),rs.getLong("guest_read"));
    }
    private Room lock(Actor a, UUID id) {
        return db.sql("SELECT * FROM friendships WHERE id=? AND (owner_id=? OR guest_id=?) FOR UPDATE")
            .param(id).param(a.id).param(a.id).query((rs,n)->map(rs))
            .optional().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
    @GetMapping
    public Directory list(@ModelAttribute(value="actor",binding=false) Actor a) {
        var contacts=db.sql("""
            SELECT f.*,m.body,m.sent_at,al.excerpt,
              (SELECT count(*) FROM friend_messages t WHERE t.room=f.id AND t.sender<>?
                AND t.id>CASE WHEN f.owner_id=? THEN f.owner_read ELSE f.guest_read END) unread
            FROM friendships f
            LEFT JOIN LATERAL (SELECT body,sent_at FROM friend_messages WHERE room=f.id ORDER BY id DESC LIMIT 1) m ON true
            LEFT JOIN friend_alerts al ON al.room=f.id AND al.recipient=? AND NOT al.reviewed AND ?
            WHERE (f.owner_id=? OR f.guest_id=?) AND (NOT f.blocked OR al.room IS NOT NULL)
            ORDER BY al.reported_at DESC NULLS LAST,m.sent_at DESC NULLS LAST,f.id
            """).params(a.id,a.id,a.id,a.parent,a.id,a.id).query((rs,n)->{
                Room r=map(rs);
                boolean visible=r.active()&&!a.parent;
                String status=r.blocked?"reported":r.active()?"active":r.accepted?"approval":r.owner(a)?"incoming":"sent";
                return new Contact(r.id,alias(r.peer(a)),status,r.approved(a),
                    visible?rs.getInt("unread"):0,visible?rs.getString("body"):null,
                    visible&&rs.getTimestamp("sent_at")!=null?rs.getTimestamp("sent_at").toInstant():null,
                    rs.getString("excerpt"));
            }).list();
        return new Directory(alias(a.id),contacts);
    }

    @PostMapping("/code")
    public Code issue(@ModelAttribute(value="actor",binding=false) Actor a) {
        child(a);
        String code="T"+FamilyController.token().substring(0,10).toUpperCase(Locale.ROOT);
        db.sql("""
            INSERT INTO friend_codes VALUES (?,?,now()+interval '10 minutes')
            ON CONFLICT(owner_id) DO UPDATE SET code_digest=excluded.code_digest,expires_at=excluded.expires_at
            """).params(a.id,digest(code)).update();
        return new Code(code);
    }
    @PostMapping("/connect")
    public Map<String,UUID> connect(@ModelAttribute(value="actor",binding=false) Actor a,@RequestBody Code input) {
        child(a);
        String code=Family.text(input.code,11).toUpperCase(Locale.ROOT);
        Family.require(code.matches("T[0-9A-F]{10}"));
        UUID owner=db.sql("""
            DELETE FROM friend_codes WHERE code_digest=? AND expires_at>now() AND owner_id<>?
            RETURNING owner_id
            """).params(digest(code),a.id).query(UUID.class).optional()
            .orElseThrow(()->new ResponseStatusException(BAD_REQUEST));
        UUID id=UUID.randomUUID();
        int created=db.sql("INSERT INTO friendships(id,owner_id,guest_id) VALUES(?,?,?) ON CONFLICT DO NOTHING")
            .params(id,owner,a.id).update();
        if (created==0) throw new ResponseStatusException(CONFLICT);
        return Map.of("id",id);
    }
    @PostMapping("/{id}/decision")
    public Map<String,Boolean> decide(@ModelAttribute(value="actor",binding=false) Actor a,@PathVariable("id") UUID id,
                                     @RequestBody Decision d) {
        Room r=lock(a,id);
        if (d.action==null || (r.blocked&&!"reviewed".equals(d.action))) throw new ResponseStatusException(CONFLICT);
        switch(d.action) {
            case "accept" -> {
                child(a);
                Family.require(r.owner(a)&&!r.accepted);
                db.sql("UPDATE friendships SET accepted=true WHERE id=?").param(id).update();
            }
            case "approve" -> {
                parent(a);
                Family.require(r.accepted);
                db.sql(r.owner(a)?"UPDATE friendships SET owner_ok=true WHERE id=?":
                    "UPDATE friendships SET guest_ok=true WHERE id=?").param(id).update();
            }
            case "decline" -> {
                Family.require(!r.active());
                db.sql("DELETE FROM friendships WHERE id=?").param(id).update();
            }
            case "block","report" -> {
                if ("report".equals(d.action)) {
                    child(a);
                    r.requireActive();
                    Family.require(d.messageId!=null);
                    int saved=db.sql("""
                        INSERT INTO friend_alerts(room,recipient,excerpt)
                        SELECT room,?,body FROM friend_messages WHERE room=? AND id=? AND sender<>?
                        """).params(a.id,id,d.messageId,a.id).update();
                    Family.require(saved==1);
                }
                db.sql("UPDATE friendships SET blocked=true WHERE id=?").param(id).update();
                db.sql("DELETE FROM friend_messages WHERE room=?").param(id).update();
            }
            case "reviewed" -> {
                parent(a);
                int updated=db.sql("UPDATE friend_alerts SET reviewed=true,excerpt='' WHERE room=? AND recipient=? AND NOT reviewed")
                    .params(id,a.id).update();
                Family.require(updated==1);
            }
            case "read" -> {
                child(a);
                r.requireActive();
                Family.require(d.messageId!=null);
                String column=r.owner(a)?"owner_read":"guest_read";
                db.sql("UPDATE friendships SET "+column+"=GREATEST("+column+",?) WHERE id=? AND EXISTS "+
                    "(SELECT 1 FROM friend_messages WHERE room=? AND id=? AND sender<>?)")
                    .params(d.messageId,id,id,d.messageId,a.id).update();
            }
            default -> throw new ResponseStatusException(BAD_REQUEST);
        }
        return Map.of("ok",true);
    }

    @GetMapping("/{id}/messages")
    public List<Message> messages(@ModelAttribute(value="actor",binding=false) Actor a,@PathVariable("id") UUID id) {
        child(a);
        Room r=lock(a,id);
        r.requireActive();
        long read=r.owner(a)?r.guestRead:r.ownerRead;
        return db.sql("SELECT id,sender,body,sticker,sent_at FROM friend_messages WHERE room=? ORDER BY id")
            .param(id).query((rs,n)->new Message(rs.getLong(1),a.id.equals(rs.getObject(2)),rs.getString(3),
                rs.getBoolean(4),rs.getTimestamp(5).toInstant(),rs.getLong(1)<=read)).list();
    }

    private static final Pattern CONTACT=Pattern.compile(
        "(?i)https?[:/]|www[.]|@|[a-z0-9-]+[.](com|net|org|io|kr|me|gg|co|app|dev|xyz|link|tv|ly)\\b|[0-9]{7}|[0-9a-f]{12}|T[0-9a-f]{10}");
    @PostMapping("/{id}/messages")
    public Map<String,Boolean> send(@ModelAttribute(value="actor",binding=false) Actor a,@PathVariable("id") UUID id,
                                  @RequestBody Draft draft) {
        child(a);
        lock(a,id).requireActive();
        Family.require(draft.nonce!=null);
        String text=Family.text(draft.text,300);
        String compact=Normalizer.normalize(text,Normalizer.Form.NFKC).replaceAll("[\\p{Z}\\s\\p{Cf}()\\-]","");
        Family.require(!compact.isEmpty());
        if (draft.sticker) Family.require(Family.STICKERS.contains(text));
        else if (CONTACT.matcher(compact).find() || compact.replaceAll("[^0-9]","").length()>=9)
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        int added=db.sql("""
            INSERT INTO friend_messages(room,sender,nonce,body,sticker) VALUES(?,?,?,?,?)
            ON CONFLICT(room,sender,nonce) DO NOTHING
            """).params(id,a.id,draft.nonce,text,draft.sticker).update();
        if(added==1) db.sql("""
            DELETE FROM friend_messages WHERE room=? AND id IN
              (SELECT id FROM friend_messages WHERE room=? ORDER BY id DESC OFFSET 100)
            """).params(id,id).update();
        return Map.of("ok",true);
    }
}
