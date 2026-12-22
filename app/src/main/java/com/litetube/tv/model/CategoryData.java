package com.litetube.tv.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Defines all top-level categories and their subcategories (country/series/sport wise).
 */
public class CategoryData {

    public static class SubCategory {
        public final String name;
        public final String searchQuery;

        public SubCategory(String name, String searchQuery) {
            this.name = name;
            this.searchQuery = searchQuery;
        }
    }

    public static class Category {
        public final String id;
        public final String title;
        public final boolean isHome;
        public final List<SubCategory> subCategories;

        public Category(String id, String title, boolean isHome, List<SubCategory> subCategories) {
            this.id = id;
            this.title = title;
            this.isHome = isHome;
            this.subCategories = subCategories;
        }
    }

    public static List<Category> getAllCategories() {
        List<Category> list = new ArrayList<>();

        list.add(new Category("home", "Home", true, new ArrayList<>()));

        list.add(new Category("movies", "Movies", false, Arrays.asList(
                new SubCategory("All Movies", "full movie hd"),
                new SubCategory("Bangladesh", "bangla full movie hd"),
                new SubCategory("India (Hindi)", "hindi full movie bollywood hd"),
                new SubCategory("South Indian", "south indian hindi dubbed full movie"),
                new SubCategory("Hollywood", "hollywood full movie english hd"),
                new SubCategory("Korean", "korean full movie english sub"),
                new SubCategory("Pakistani", "pakistani full movie hd")
        )));

        list.add(new Category("drama", "Drama", false, Arrays.asList(
                new SubCategory("All Drama", "new drama full episode"),
                new SubCategory("Bangladesh (Natok)", "bangla new natok 2026"),
                new SubCategory("Pakistani", "pakistani drama latest episode"),
                new SubCategory("Turkish", "turkish drama urdu hindi dubbed"),
                new SubCategory("Korean (K-Drama)", "korean drama full episode"),
                new SubCategory("Indian Serial", "hindi tv serial latest episode")
        )));

        list.add(new Category("songs", "Songs", false, Arrays.asList(
                new SubCategory("All Songs", "hit music video songs hd"),
                new SubCategory("Bangladesh", "bangla new song music video"),
                new SubCategory("India (Hindi)", "hindi bollywood hit songs"),
                new SubCategory("English / Pop", "english hit songs music video"),
                new SubCategory("Islamic / Nasheed", "islamic nasheed gojol bangla"),
                new SubCategory("Coke Studio", "coke studio bangla music")
        )));

        list.add(new Category("cartoons", "Cartoons", false, Arrays.asList(
                new SubCategory("All Cartoons", "cartoon full episode kids"),
                new SubCategory("Tom & Jerry", "tom and jerry full episodes"),
                new SubCategory("Motu Patlu", "motu patlu cartoon hindi bangla"),
                new SubCategory("Doraemon", "doraemon cartoon full episode"),
                new SubCategory("Oggy", "oggy and the cockroaches full episode"),
                new SubCategory("Mr. Bean", "mr bean animated series"),
                new SubCategory("Peppa Pig", "peppa pig full episodes"),
                new SubCategory("Meena Cartoon", "meena cartoon bangla full")
        )));

        list.add(new Category("news", "News", false, Arrays.asList(
                new SubCategory("Bangladesh", "bangladesh latest news live bangla"),
                new SubCategory("India", "india latest news hindi live"),
                new SubCategory("International", "bbc al jazeera world news"),
                new SubCategory("Tech & Science", "technology science news documentary")
        )));

        list.add(new Category("sports", "Sports", false, Arrays.asList(
                new SubCategory("All Sports", "sports highlights live match"),
                new SubCategory("Cricket", "cricket match highlights"),
                new SubCategory("Football", "football match highlights goals"),
                new SubCategory("Badminton", "badminton tournament highlights"),
                new SubCategory("Wrestling / WWE", "wrestling wwe highlights"),
                new SubCategory("Racing / F1", "formula 1 motogp race highlights")
        )));

        return list;
    }

    public static List<String> getHomeRandomQueries() {
        return Arrays.asList(
                "bangla natok",
                "cricket highlights",
                "tom and jerry",
                "hindi songs",
                "science documentary 4k",
                "bangladesh travel vlog",
                "football goals highlights",
                "cooking recipe bangla"
        );
    }
}
