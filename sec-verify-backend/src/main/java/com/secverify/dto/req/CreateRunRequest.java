package com.secverify.dto.req;

import lombok.Data;

import javax.validation.constraints.NotBlank;

@Data
public class CreateRunRequest {
    @NotBlank(message = "任务名称不能为空")
    private String name;
}
