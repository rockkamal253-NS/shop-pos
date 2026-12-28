package com.example.shoppos.product;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The category form must reach the browser complete, with a form that posts to the right address. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CategoryPagesTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private ProductRepository products;

    private Category drinks;

    @BeforeEach
    void setUp() {
        drinks = categories.saveAndFlush(new Category("Page test drinks"));
        categories.saveAndFlush(new Category("Page test snacks"));
    }

    @Test
    void newPageShowsAFormThatCreates() throws Exception {
        assertThat(page(get("/categories/new")))
                .contains("action=\"/categories\"", "name=\"name\"", "Create</button>");

        mvc.perform(post("/categories").param("id", "").param("name", "Page test fruit")
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/categories"));
        assertThat(categories.findAll()).extracting(Category::getName).contains("Page test fruit");
    }

    @Test
    void editPageShowsAFormThatRenames() throws Exception {
        String url = "/categories/" + drinks.getId();
        assertThat(page(get(url + "/edit")))
                .contains("action=\"" + url + "\"", "value=\"Page test drinks\"", "Save changes</button>");

        mvc.perform(post(url).param("id", drinks.getId().toString()).param("name", "Page test juice")
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/categories"));
        assertThat(categories.findById(drinks.getId()).orElseThrow().getName()).isEqualTo("Page test juice");
    }

    @Test
    void refusedNamesShowTheFormAgainWithTheError() throws Exception {
        String url = "/categories/" + drinks.getId();
        assertThat(page(post("/categories").param("name", " ").with(csrf())))
                .contains("action=\"/categories\"", "class=\"field-error\"");
        assertThat(page(post("/categories").param("name", "Page test snacks").with(csrf())))
                .contains("action=\"/categories\"", "class=\"field-error\"");
        assertThat(page(post(url).param("id", drinks.getId().toString()).param("name", "Page test snacks").with(csrf())))
                .contains("action=\"" + url + "\"", "class=\"field-error\"");
    }

    @Test
    void emptyCategoryCanBeDeleted() throws Exception {
        delete(drinks.getId()).andExpect(redirectedUrl("/categories"))
                .andExpect(flash().attribute("toastSuccess", "Category deleted."));
        assertThat(categories.existsById(drinks.getId())).isFalse();
    }

    @Test
    void categoryWithProductsIsKept() throws Exception {
        products.saveAndFlush(new Product("Page test tea", "PAGE-1", "PAGE-1", drinks,
                BigDecimal.ONE, BigDecimal.TEN, 5, 1, true));
        delete(drinks.getId()).andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("toastError",
                        "This category still has products. Move them to another category first."));
        assertThat(categories.existsById(drinks.getId())).isTrue();
    }

    @Test
    void unknownCategoryIsNotFound() throws Exception {
        delete(-1L).andExpect(status().isNotFound());
        mvc.perform(post("/categories/-1").param("name", "Page test none")
                .with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isNotFound());
    }

    private ResultActions delete(Long id) throws Exception {
        return mvc.perform(post("/categories/" + id + "/delete").with(user("admin").roles("ADMIN")).with(csrf()));
    }

    private String page(MockHttpServletRequestBuilder request) throws Exception {
        String html = mvc.perform(request.with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html.trim()).endsWith("</html>");
        return html;
    }
}
