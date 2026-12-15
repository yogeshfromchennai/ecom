package com.shopkube.product;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * REQ-002 TEST-2 (product): characterization of the existing list, get and reserve behaviour, captured on unchanged
 * code. Standalone MockMvc, no network. A fresh controller per test keeps stock independent between tests.
 */
class ProductControllerCharacterizationTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ProductController()).build();
    }

    @Test
    void listReturnsSixSeededProductsOrderedById() throws Exception {
        mvc.perform(get("/products"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(6))
            .andExpect(jsonPath("$[0].id").value(1))
            .andExpect(jsonPath("$[0].name").value("Wireless Headphones"))
            .andExpect(jsonPath("$[0].price").value(79.99))
            .andExpect(jsonPath("$[0].stock").value(25))
            .andExpect(jsonPath("$[5].id").value(6))
            .andExpect(jsonPath("$[5].name").value("Laptop Stand"));
    }

    @Test
    void getReturnsTheProduct() throws Exception {
        mvc.perform(get("/products/3"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(3))
            .andExpect(jsonPath("$.name").value("4K Monitor"))
            .andExpect(jsonPath("$.price").value(329.0))
            .andExpect(jsonPath("$.stock").value(8));
    }

    @Test
    void getUnknownProductIsNotFound() throws Exception {
        mvc.perform(get("/products/999")).andExpect(status().isNotFound());
    }

    @Test
    void reserveTakesStockAndReturnsTheProduct() throws Exception {
        mvc.perform(post("/products/1/reserve").contentType(MediaType.APPLICATION_JSON).content("{\"qty\":5}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(1))
            .andExpect(jsonPath("$.stock").value(20));
        mvc.perform(get("/products/1")).andExpect(jsonPath("$.stock").value(20));
    }

    @Test
    void reserveMoreThanStockIsConflictAndLeavesStockUnchanged() throws Exception {
        mvc.perform(post("/products/3/reserve").contentType(MediaType.APPLICATION_JSON).content("{\"qty\":9}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error").value("only 8 left of 4K Monitor"));
        mvc.perform(get("/products/3")).andExpect(jsonPath("$.stock").value(8));
    }

    @Test
    void reserveExactStockSucceedsThenNextReserveConflicts() throws Exception {
        mvc.perform(post("/products/3/reserve").contentType(MediaType.APPLICATION_JSON).content("{\"qty\":8}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.stock").value(0));
        mvc.perform(post("/products/3/reserve").contentType(MediaType.APPLICATION_JSON).content("{\"qty\":1}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error").value("only 0 left of 4K Monitor"));
    }

    @Test
    void reserveZeroOrNegativeQuantityIsConflict() throws Exception {
        mvc.perform(post("/products/1/reserve").contentType(MediaType.APPLICATION_JSON).content("{\"qty\":0}"))
            .andExpect(status().isConflict());
        mvc.perform(post("/products/1/reserve").contentType(MediaType.APPLICATION_JSON).content("{\"qty\":-1}"))
            .andExpect(status().isConflict());
        mvc.perform(get("/products/1")).andExpect(jsonPath("$.stock").value(25));
    }

    @Test
    void reserveUnknownProductIsNotFound() throws Exception {
        mvc.perform(post("/products/999/reserve").contentType(MediaType.APPLICATION_JSON).content("{\"qty\":1}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error").value("product not found"));
    }
}
