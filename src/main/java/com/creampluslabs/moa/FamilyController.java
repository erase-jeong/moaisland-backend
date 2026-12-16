package com.creampluslabs.moa;

import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping(value="/api/family",headers="X-Moa=1")
@Transactional
public class FamilyController {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final boolean secure;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Set<String> PARENT = Set.of("grant","review","addCoupon","correct","settings","logout","unlock","mission","reward","retry");

    public FamilyController(JdbcClient db, ObjectMapper json, @Value("${moa.secure:false}") boolean secure) {
        this.db=db; this.json=json; this.secure=secure;
    }
    @ModelAttribute
    void noCache(HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); }
    record Setup(String name, String pin, Boolean analytics) {}
    record Change(long revision, Family.Action action) {}
    record Snapshot(long revision, Family state) {}
    record Row(UUID id, long revision, String state, String hash, boolean parent, boolean blocked, boolean child, long lastChange) {}
    static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
    static String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException ex) { throw new IllegalStateException(ex); }
    }
    private static String pinHash(String pin, UUID id) {
        Family.require(pin != null && pin.matches("[0-9]{4}"));
        var spec = new PBEKeySpec(pin.toCharArray(),id.toString().getBytes(StandardCharsets.UTF_8),600000,256);
        try {
            return HexFormat.of().formatHex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).getEncoded());
        } catch (GeneralSecurityException ex) { throw new IllegalStateException(ex); }
        finally { spec.clearPassword(); }
    }
    private Row row(String cookie, String parent, boolean lock) {
        return db.sql("""
            SELECT family_id, revision, state::text, pin_hash,
              device_hash=? AND parent_hash=? AND parent_until>now(), retry_at>now(),device_hash<>?,COALESCE(last_change,revision)
            FROM family_accounts WHERE (device_hash=? OR child_hash=?)
            """ + (lock?" FOR UPDATE":"")).param(digest(cookie)).param(digest(parent)).param(digest(cookie))
            .param(digest(cookie)).param(digest(cookie))
            .query((rs,i)->new Row(rs.getObject(1,UUID.class),rs.getLong(2),rs.getString(3),
                rs.getString(4),rs.getBoolean(5),rs.getBoolean(6),rs.getBoolean(7),rs.getLong(8)))
            .optional().orElseThrow(()->new ResponseStatusException(UNAUTHORIZED));
    }
    private Snapshot visible(long revision, Family state) {
        if (!state.locked) return new Snapshot(revision,state);
        Family restricted = new Family();
        restricted.profile=state.profile;
        restricted.locked=true;
        return new Snapshot(revision,restricted);
    }
    @GetMapping
    public Snapshot load(@CookieValue(name="moa_device",defaultValue="") String cookie) {
        if (cookie.isEmpty()) return new Snapshot(0,null);
        if (db.sql("SELECT count(*) FROM family_accounts WHERE device_hash=? OR child_hash=?")
                .param(digest(cookie)).param(digest(cookie)).query(Integer.class).single()==0)
            return new Snapshot(0,null);
        Row r=row(cookie,"",false);
        return visible(r.revision,json.readValue(r.state,Family.class));
    }
    @PostMapping("/setup")
    public ResponseEntity<Snapshot> setup(@RequestBody Setup input,
            @CookieValue(name="moa_device",defaultValue="") String existing) {
        checkEmpty(existing);
        UUID id=UUID.randomUUID();
        String device=token();
        Family state=new Family();
        state.profile=Map.of("name",Family.text(input.name,12),"hash","server","salt","server");
        // Usage analytics stay off unless the guardian explicitly opted in.
        state.settings.put("analytics",Boolean.TRUE.equals(input.analytics));
        String hash=pinHash(input.pin,id);
        db.sql("INSERT INTO families(id) VALUES(?)").param(id).update();
        db.sql("INSERT INTO family_accounts(family_id,device_hash,pin_hash,state) VALUES(?,?,?,?::jsonb)")
            .param(id).param(digest(device)).param(hash).param(json.writeValueAsString(state)).update();
        return withDevice(device,visible(1,state));
    }
    private ResponseEntity<Snapshot> withDevice(String device, Snapshot snapshot) {
        String cookie=ResponseCookie.from("moa_device",device).path("/api/family").httpOnly(true)
            .sameSite("Strict").secure(secure).maxAge(31536000).build().toString();
        return ResponseEntity.ok().header("Set-Cookie",cookie).body(snapshot);
    }
    private void checkEmpty(String key) {
        if (!key.isEmpty() && db.sql("SELECT count(*) FROM family_accounts WHERE device_hash=? OR child_hash=?")
            .param(digest(key)).param(digest(key)).query(Integer.class).single()>0)
            throw new ResponseStatusException(CONFLICT);
    }
    record Invite(String code) {}
    @PostMapping("/invite")
    public Invite invite(@CookieValue("moa_device") String cookie,
            @RequestHeader(name="X-Moa-Parent",defaultValue="") String parent) {
        Row r=row(cookie,parent,true);
        if (!r.parent) throw new ResponseStatusException(FORBIDDEN);
        String code=token().substring(0,12).toUpperCase(Locale.ROOT);
        db.sql("UPDATE family_accounts SET invite_hash=?,invite_until=now()+interval '10 minutes' WHERE family_id=?")
            .param(digest(code)).param(r.id).update();
        return new Invite(code);
    }

    @PostMapping("/disconnect")
    public Map<String,Boolean> disconnect(@CookieValue("moa_device") String cookie,
            @RequestHeader(name="X-Moa-Parent",defaultValue="") String parent) {
        Row r=row(cookie,parent,true);
        if (!r.parent) throw new ResponseStatusException(FORBIDDEN);
        db.sql("UPDATE family_accounts SET child_hash=NULL,invite_hash=NULL,invite_until=NULL WHERE family_id=?")
            .param(r.id).update();
        return Map.of("ok",true);
    }

    @PostMapping("/join")
    public ResponseEntity<Snapshot> join(@RequestBody Invite invite,
            @CookieValue(name="moa_device",defaultValue="") String current) {
        checkEmpty(current);
        String code=Family.text(invite.code,12).toUpperCase(Locale.ROOT);
        Family.require(code.matches("[0-9A-F]{12}"));
        String device=token();
        var snapshot=db.sql("""
            UPDATE family_accounts SET child_hash=?,invite_hash=NULL,invite_until=NULL
            WHERE invite_hash=? AND invite_until>now() AND state->>'locked'='false'
            RETURNING revision,state::text
            """).param(digest(device)).param(digest(code))
            .query((rs,i)->visible(rs.getLong(1),json.readValue(rs.getString(2),Family.class)))
            .optional().orElseThrow(()->new ResponseStatusException(FORBIDDEN));
        return withDevice(device,snapshot);
    }

    @GetMapping("/sync")
    public Map<String,Object> sync(@CookieValue("moa_device") String cookie,
            @RequestHeader(name="X-Moa-Parent",defaultValue="") String parent) {
        String key=digest(cookie);
        return db.sql("""
            SELECT revision, device_hash<>?, COALESCE(device_hash=? AND parent_hash=? AND parent_until>now(),false)
            FROM family_accounts WHERE device_hash=? OR child_hash=?
            """).param(key).param(key).param(digest(parent)).param(key).param(key)
            .<Map<String,Object>>query((rs,i)->Map.of("revision",rs.getLong(1),"child",rs.getBoolean(2),"parent",rs.getBoolean(3)))
            .optional().orElseThrow(()->new ResponseStatusException(UNAUTHORIZED));
    }

    @PostMapping("/verify")
    public ResponseEntity<?> verifyPin(@CookieValue("moa_device") String cookie,@RequestBody Setup input) {
        Row r=row(cookie,"",true);
        if (r.child) throw new ResponseStatusException(FORBIDDEN);
        if (r.blocked) return ResponseEntity.status(TOO_MANY_REQUESTS).build();
        if (!MessageDigest.isEqual(HexFormat.of().parseHex(r.hash),HexFormat.of().parseHex(pinHash(input.pin,r.id)))) {
            db.sql("""
                UPDATE family_accounts SET failed_attempts=(failed_attempts+1)%5,
                 retry_at=CASE WHEN failed_attempts>=4 THEN now()+interval '30 seconds' END
                 WHERE family_id=?
                """).param(r.id).update();
            return ResponseEntity.status(FORBIDDEN).build();
        }
        String parent=token();
        db.sql("""
            UPDATE family_accounts SET failed_attempts=0,retry_at=NULL,parent_hash=?,
              parent_until=now()+interval '15 minutes' WHERE family_id=?
            """).param(digest(parent)).param(r.id).update();
        return ResponseEntity.ok(Map.of("token",parent));
    }
    @PostMapping("/actions")
    public Snapshot update(@CookieValue("moa_device") String cookie,
        @RequestHeader(name="X-Moa-Parent",defaultValue="") String parent,@RequestBody Change change) {
        Row r=row(cookie,parent,true);
        Family.require(change.action!=null && change.action.type()!=null);
        String type=change.action.type();
        if (PARENT.contains(type) && !r.parent) throw new ResponseStatusException(FORBIDDEN);
        // The row is locked. Rebase over read receipts only, never over another payment.
        if (change.revision < 1 || change.revision > r.revision ||
            (change.revision < r.lastChange && !type.equals("seen")))
            throw new ResponseStatusException(CONFLICT);
        Family state=json.readValue(r.state,Family.class);
        int before=state.entries.size();
        if (!parent.isEmpty() && !r.parent) throw new ResponseStatusException(FORBIDDEN);
        state.apply(change.action,r.parent);
        long revision=r.revision+1;
        if (state.entries.size()>before) {
            var entry=state.entries.getFirst();
            db.sql("INSERT INTO ledger(family_id,entry_id,revision,entry) VALUES(?,?,?,?::jsonb)")
                .param(r.id).param(UUID.fromString((String)entry.get("id"))).param(revision)
                .param(json.writeValueAsString(entry)).update();
        }
        db.sql("""
            UPDATE family_accounts SET revision=?,last_change=?,state=?::jsonb,
            parent_hash=CASE WHEN ? THEN NULL ELSE parent_hash END WHERE family_id=?
            """).param(revision).param(type.equals("seen")?r.lastChange:revision).param(json.writeValueAsString(state))
            .param(type.equals("logout") || type.equals("unlock")).param(r.id).update();
        return visible(revision,state);
    }
}
