package com.example.shoppos.common.web;

import com.example.shoppos.product.Category;
import com.example.shoppos.product.CategoryRepository;
import com.example.shoppos.product.ProductService;
import com.example.shoppos.user.UserPrincipal;
import com.example.shoppos.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A mistake in the request is answered as such, not as a server error, and the message names the real cause. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@WithMockUser(roles = "ADMIN") // for stubbing the locked service; the requests bring their own user
class WrongRequestTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserRepository users;

    @Autowired
    private CategoryRepository categories;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private ProductService products;

    private ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(csrf())
                .with(user(new UserPrincipal(users.findByUsername("admin").orElseThrow()))));
    }

    private void assertWrongRequestPage(ResultActions result) throws Exception {
        String html = result.andExpect(content().string(containsString("Test Admin")))
                .andExpect(content().string(containsString("This request could not be handled")))
                .andExpect(content().string(not(containsString("Something went wrong"))))
                .andReturn().getResponse().getContentAsString();
        assertThat(html.trim()).endsWith("</html>");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/inventory/movements", "/sales?from=nonsense", "/sales?cashierId=abc"})
    void missingOrUnreadableValueIs400(String url) throws Exception {
        assertWrongRequestPage(send(get(url)).andExpect(status().isBadRequest()));
    }

    @Test
    void missingValueInAFormIs400() throws Exception {
        assertWrongRequestPage(send(post("/admin/users/1/enabled")).andExpect(status().isBadRequest()));
        assertWrongRequestPage(send(post("/pos/cart/discount")).andExpect(status().isBadRequest()));
    }

    @Test
    void wrongMethodIs405AndNamesTheAllowedOne() throws Exception {
        assertWrongRequestPage(send(get("/pos/checkout")).andExpect(status().isMethodNotAllowed())
                .andExpect(header().string("Allow", "POST")));
        assertWrongRequestPage(send(put("/categories/new")).andExpect(status().isMethodNotAllowed()));
    }

    @Test
    void anUnusedBodyTypeDoesNotCauseAServerError() throws Exception {
        send(post("/categories").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("field-error")));
    }

    /** Two people save the same value at the same moment: both checks pass, the database refuses the second. */
    @Test
    void duplicateFoundByTheDatabaseIsCalledADuplicate() throws Exception {
        categories.saveAndFlush(new Category("Wrong request test"));
        doAnswer(call -> jdbc.update("insert into categories (name) values ('Wrong request test')"))
                .when(products).search(any(), anyInt());

        send(get("/products")).andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("toastError",
                        "Another record already uses this value. Please choose a different one."));
    }

    @Test
    void recordInUseKeepsItsOwnMessage() throws Exception {
        Category category = categories.saveAndFlush(new Category("Wrong request test"));
        jdbc.update("insert into products (name, sku, barcode, category_id, cost_price, sell_price, stock_quantity,"
                + " low_stock_threshold, active) values ('W', 'W-1', 'W-1', ?, 1, 2, 0, 0, true)", category.getId());
        doAnswer(call -> jdbc.update("delete from categories where id = ?", category.getId()))
                .when(products).search(any(), anyInt());

        send(get("/products")).andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("toastError",
                        "This record is referenced by other data and cannot be changed or removed."));
    }
}
