package com.box.l10n.mojito.rest.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.asset.VirtualAssetService;
import com.box.l10n.mojito.service.asset.VirtualAssetTextUnit;
import com.box.l10n.mojito.service.asset.VirtualTextUnitBatchUpdateJobInput;
import java.util.List;
import org.junit.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

public class VirtualAssetTextUnitJsonTest {
  @Test
  public void rejectsNegativePositionsBeforeQueuingSourceUpdates() throws Exception {
    var controller = new VirtualAssetWS();
    controller.virtualAssetService = mock(VirtualAssetService.class);
    var mvc = MockMvcBuilders.standaloneSetup(controller).build();
    for (var method : List.of(HttpMethod.POST, HttpMethod.PUT)) {
      mvc.perform(
              request(method, "/api/virtualAssets/1/textUnits")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      [{"name":"first","contextPosition":0},{"name":"second","contextPosition":-1}]
                      """))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(controller.virtualAssetService);
  }

  @Test
  public void omittedAndNullPositionsBothBindToNull() {
    ObjectMapper mapper = new ObjectMapper();
    for (String json : List.of("{}", "{\"contextPosition\":null}")) {
      assertThat(mapper.readValueUnchecked(json, VirtualAssetTextUnit.class).getContextPosition())
          .isNull();
    }
  }

  @Test
  public void preservesClientPositionInQueuedJob() {
    var client = new com.box.l10n.mojito.rest.entity.VirtualAssetTextUnit();
    client.setContextPosition(7);
    ObjectMapper mapper = new ObjectMapper();
    var request =
        mapper.readValueUnchecked(
            mapper.writeValueAsStringUnchecked(client), VirtualAssetTextUnit.class);
    var job = new VirtualTextUnitBatchUpdateJobInput();
    job.setVirtualAssetTextUnits(List.of(request));

    var queued =
        mapper.readValueUnchecked(
            mapper.writeValueAsStringUnchecked(job), VirtualTextUnitBatchUpdateJobInput.class);
    assertThat(queued.getVirtualAssetTextUnits().getFirst().getContextPosition()).isEqualTo(7);
  }
}
