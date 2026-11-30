package service;

import dao.ProductDAO;
import dao.RecommendationDAO;
import model.Product;
import util.ProductEmbeddingCache;
import util.VectorUtil;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Personalizes ordinary catalog slots using CLIP vectors and a title/description fallback. */
public class RecommendationService {
    private final RecommendationDAO dao = new RecommendationDAO();

    public boolean personalize(int userId, List<Product> products, ProductDAO productDAO) {
        if (userId <= 0 || products == null || products.size() < 2 || productDAO == null) return false;
        RecommendationDAO.ProfileSignals signals = dao.getSignals(userId);
        if (signals.interests.isEmpty() && signals.searchTerms.isEmpty()) return false;

        Map<Integer,float[]> vectors = ProductEmbeddingCache.getVectorCache();
        List<float[]> profileParts = new ArrayList<>();
        List<String> allTerms = new ArrayList<>(signals.searchTerms);
        for (RecommendationDAO.Interest interest : signals.interests) {
            if (interest.title != null && !interest.title.trim().isEmpty()) allTerms.add(interest.title);
            float[] vector = vectors.get(interest.productId);
            if (vector != null && vector.length > 0) {
                float weight = "PURCHASE".equals(interest.type) ? 3f : "FAVORITE".equals(interest.type) ? 2.5f : "POST".equals(interest.type) ? 0.5f : 1f;
                profileParts.add(weight(vector, weight));
            }
        }
        if (!signals.searchTerms.isEmpty() && ClipEmbeddingService.isServiceAvailable()) {
            for (String term : signals.searchTerms) {
                float[] vector = ClipEmbeddingService.getEmbeddingFromText(term);
                if (vector.length > 0) profileParts.add(weight(vector, 2f));
            }
        }

        List<Product> candidates = productDAO.getRecommendationCandidates(allTerms);
        Map<Integer,Product> pool = new LinkedHashMap<>();
        for (Product p : products) pool.put(p.getId(),p);
        for (Product p : candidates) pool.putIfAbsent(p.getId(),p);
        if (pool.isEmpty()) return false;

        float[] profile = profileParts.isEmpty() ? null : mean(profileParts);
        Map<Integer,Double> scores = new HashMap<>();
        for (Product p : pool.values()) {
            boolean currentlyPinned=p.isPinned() && p.getPinnedUntil()!=null && p.getPinnedUntil().after(new java.util.Date());
            // Never select a paid placement as a recommendation candidate.
            if (currentlyPinned || p.getPriorityLevel()>0 || p.getBumpedAt()!=null) continue;
            float[] vector=vectors.get(p.getId());
            double score=profile!=null && vector!=null ? VectorUtil.cosineSimilarity(profile,vector)*3d : 0d;
            score += lexicalScore(p, signals);
            scores.put(p.getId(),score);
        }

        List<Integer> slots = new ArrayList<>();
        for (int i=0;i<products.size();i++) {
            Product p=products.get(i);
            boolean currentlyPinned=p.isPinned() && p.getPinnedUntil()!=null && p.getPinnedUntil().after(new java.util.Date());
            if (!currentlyPinned && p.getPriorityLevel()==0 && p.getBumpedAt()==null) slots.add(i);
        }
        if (slots.isEmpty()) return false;

        List<Product> ranked = new ArrayList<>();
        for (Product p : pool.values()) if (scores.containsKey(p.getId())) ranked.add(p);
        ranked.sort(Comparator.comparingDouble((Product p)->scores.getOrDefault(p.getId(),0d)).reversed()
                .thenComparing(Comparator.comparing(Product::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())).reversed()));
        if (ranked.isEmpty()) return false;

        java.util.Set<Integer> used = new java.util.HashSet<>();
        List<Product> selected = new ArrayList<>();
        for (Product p : ranked) {
            if (used.add(p.getId())) selected.add(p);
            if (selected.size() == slots.size()) break;
        }
        // If catalog matches are sparse, preserve the remaining catalog items in their old order.
        for (int index : slots) {
            if (selected.size() >= slots.size()) break;
            Product fallback=products.get(index);
            if (used.add(fallback.getId())) selected.add(fallback);
        }
        for(int i=0;i<slots.size();i++) products.set(slots.get(i),selected.get(i));
        return !signals.searchTerms.isEmpty() || !signals.interests.isEmpty();
    }

    private double lexicalScore(Product product, RecommendationDAO.ProfileSignals signals) {
        String title=normalize(product.getTitle());
        String description=normalize(product.getDescription());
        double score=0;
        for(String term:signals.searchTerms) score += textMatch(normalize(term),title,description)*3.0;
        for(RecommendationDAO.Interest interest:signals.interests) {
            if(interest.title==null || interest.title.trim().isEmpty()) continue;
            double weight="PURCHASE".equals(interest.type)?2.0:"FAVORITE".equals(interest.type)?1.8:"POST".equals(interest.type)?0.35:1.0;
            score += textMatch(normalize(interest.title),title,description)*weight;
        }
        return score;
    }

    private double textMatch(String query,String title,String description) {
        if(query.isEmpty()) return 0;
        double score=0;
        if(title.contains(query)) score+=4;
        else if(description.contains(query)) score+=1.5;
        String[] tokens=query.split("\\s+");
        int matched=0;
        for(String token:tokens) {
            if(token.length()<2 || STOP_WORDS.contains(token)) continue;
            if(title.contains(token)) { score+=1.5; matched++; }
            else if(description.contains(token)) { score+=0.5; matched++; }
        }
        if(tokens.length>1 && matched>=2) score+=matched*0.5;
        return score;
    }

    private String normalize(String value) {
        if(value==null) return "";
        String normalized=Normalizer.normalize(value.toLowerCase(java.util.Locale.ROOT),Normalizer.Form.NFD)
                .replaceAll("\\p{M}+","").replace('đ','d');
        return normalized.replaceAll("[^a-z0-9]+"," ").trim().replaceAll("\\s+"," ");
    }
    private static final java.util.Set<String> STOP_WORDS=java.util.Set.of("va","cua","cho","voi","can","muon","tim","mua","ban","mot","nhung","cac","da","co");
    private float[] weight(float[] vector,float factor){float[] result=vector.clone();for(int i=0;i<result.length;i++)result[i]*=factor;return result;}
    private float[] mean(List<float[]> values){
        int size=values.get(0).length;float[] result=new float[size];int count=0;
        for(float[] v:values){if(v.length!=size)continue;for(int i=0;i<size;i++)result[i]+=v[i];count++;}
        if(count>0)for(int i=0;i<size;i++)result[i]/=count;return result;
    }
}
