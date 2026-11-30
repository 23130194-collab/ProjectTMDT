package dao;

import util.DBContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Stores explicit, account-scoped signals used to build a recommendation profile. */
public class RecommendationDAO {
    public void recordView(int userId, int productId) {
        record(userId, "VIEW", productId, null);
    }

    public void recordSearch(int userId, String term) {
        if (term == null || term.trim().isEmpty()) return;
        record(userId, "SEARCH", null, term.trim().substring(0, Math.min(100, term.trim().length())));
    }

    private void record(int userId, String type, Integer productId, String term) {
        String sql = "INSERT INTO recommendation_events (user_id,event_type,product_id,search_term) " +
                "SELECT ?,?,?,? WHERE EXISTS (SELECT 1 FROM users WHERE id=?)";
        try (Connection c = DBContext.getConnection(); PreparedStatement p = c.prepareStatement(sql)) {
            p.setInt(1, userId); p.setString(2, type);
            if (productId == null) p.setNull(3, java.sql.Types.INTEGER); else p.setInt(3, productId);
            p.setString(4, term); p.setInt(5, userId); p.executeUpdate();
        } catch (SQLException e) { System.err.println("[RecommendationDAO] Could not record signal: " + e.getMessage()); }
    }

    /** Recent query phrases and products the user viewed, saved, or purchased. */
    public ProfileSignals getSignals(int userId) {
        ProfileSignals result = new ProfileSignals();
        String sql = "(SELECT e.product_id, e.event_type, e.created_at, p.title FROM recommendation_events e " +
                "JOIN products p ON p.id=e.product_id WHERE e.user_id=? AND e.event_type='VIEW' AND e.product_id IS NOT NULL ORDER BY e.created_at DESC LIMIT 30) " +
                "UNION ALL (SELECT f.product_id, 'FAVORITE', f.created_at, p.title FROM favorites f JOIN products p ON p.id=f.product_id WHERE f.user_id=?) " +
                "UNION ALL (SELECT o.product_id, 'PURCHASE', o.created_at, p.title FROM orders o JOIN products p ON p.id=o.product_id WHERE o.buyer_id=? AND o.status IN ('DEPOSITED','SHIPPING','COMPLETED')) " +
                "UNION ALL (SELECT p.id, 'POST', p.created_at, p.title FROM products p WHERE p.user_id=? AND p.status='ACTIVE' ORDER BY p.created_at DESC LIMIT 10)";
        try (Connection c = DBContext.getConnection(); PreparedStatement p = c.prepareStatement(sql)) {
            p.setInt(1,userId); p.setInt(2,userId); p.setInt(3,userId); p.setInt(4,userId);
            try (ResultSet rs=p.executeQuery()) { while(rs.next()) result.interests.add(new Interest(rs.getInt(1), rs.getString(2), rs.getString(4))); }
        } catch(SQLException e) { System.err.println("[RecommendationDAO] Could not load product signals: " + e.getMessage()); }
        String searches = "SELECT search_term FROM recommendation_events WHERE user_id=? AND event_type='SEARCH' AND search_term IS NOT NULL ORDER BY created_at DESC LIMIT 10";
        try (Connection c=DBContext.getConnection(); PreparedStatement p=c.prepareStatement(searches)) {
            p.setInt(1,userId); try(ResultSet rs=p.executeQuery()){while(rs.next())result.searchTerms.add(rs.getString(1));}
        } catch(SQLException e) { System.err.println("[RecommendationDAO] Could not load searches: " + e.getMessage()); }
        return result;
    }

    public static class ProfileSignals {
        public final List<Interest> interests = new ArrayList<>();
        public final List<String> searchTerms = new ArrayList<>();
    }
    public static class Interest {
        public final int productId; public final String type; public final String title;
        public Interest(int productId, String type, String title) { this.productId=productId; this.type=type; this.title=title; }
    }
}
