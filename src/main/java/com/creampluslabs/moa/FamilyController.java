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
    private static final Set<String> PARENT = Set.of("grant","review","addCoupon","correct","settings","logout","unlock");

    public FamilyController(JdbcClient db, ObjectMapper json, @Value("${moa.secure:false}") boolean secure) {
        this.db=db; this.json=json; this.secure=secure;
    }
    @ModelAttribute
    void noCache(HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); }
    record Setup(String name, String pin) {}
    record Change(long revision, Family.Action action) {}
    record Snapshot(long revision, Family state) {}
    record Row(UUID id, long revision, String state, String hash, boolean parent, boolean blocked) {}
    private static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
    private static String digest(String token) {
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
              parent_hash=? AND parent_until>now(), retry_at>now()
            FROM family_accounts WHERE device_hash=?
            """ + (lock?" FOR UPDATE":"")).param(digest(parent)).param(digest(cookie))
            .query((rs,i)->new Row(rs.getObject(1,UUID.class),rs.getLong(2),rs.getString(3),
                rs.getString(4),rs.getBoolean(5),rs.getBoolean(6)))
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
        Row r=row(cookie,"",false);
        return visible(r.revision,json.readValue(r.state,Family.class));
    }
    @PostMapping("/setup")
    public ResponseEntity<Snapshot> setup(@RequestBody Setup input,
            @CookieValue(name="moa_device",defaultValue="") String existing) {
        if (!existing.isEmpty()) throw new ResponseStatusException(CONFLICT);
        UUID id=UUID.randomUUID();
        String device=token();
        Family state=new Family();
        state.profile=Map.of("name",Family.text(input.name,12),"hash","server","salt","server");
        String hash=pinHash(input.pin,id);
        db.sql("INSERT INTO families(id) VALUES(?)").param(id).update();
        db.sql("INSERT INTO family_accounts(family_id,device_hash,pin_hash,state) VALUES(?,?,?,?::jsonb)")
            .param(id).param(digest(device)).param(hash).param(json.writeValueAsString(state)).update();
        String cookie=ResponseCookie.from("moa_device",device).path("/api/family").httpOnly(true)
            .sameSite("Strict").secure(secure).maxAge(31536000).build().toString();
        return ResponseEntity.ok().header("Set-Cookie",cookie).body(visible(1,state));
    }
    @PostMapping("/verify")
    public ResponseEntity<?> verifyPin(@CookieValue("moa_device") String cookie,@RequestBody Setup input) {
        Row r=row(cookie,"",true);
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
        if (change.revision!=r.revision) throw new ResponseStatusException(CONFLICT);
        Family state=json.readValue(r.state,Family.class);
        int before=state.entries.size();
        state.apply(change.action);
        long revision=r.revision+1;
        if (state.entries.size()>before) {
            var entry=state.entries.getFirst();
            db.sql("INSERT INTO ledger(family_id,entry_id,revision,entry) VALUES(?,?,?,?::jsonb)")
                .param(r.id).param(UUID.fromString((String)entry.get("id"))).param(revision)
                .param(json.writeValueAsString(entry)).update();
        }
        db.sql("""
            UPDATE family_accounts SET revision=?,state=?::jsonb,
            parent_hash=CASE WHEN ? THEN NULL ELSE parent_hash END WHERE family_id=?
            """).param(revision).param(json.writeValueAsString(state))
            .param(type.equals("logout") || type.equals("unlock")).param(r.id).update();
        return visible(revision,state);
    }
}
