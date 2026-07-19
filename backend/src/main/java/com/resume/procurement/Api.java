package com.resume.procurement;
public record Api<T>(int code,String message,T data){public static <T> Api<T> ok(T x){return new Api<>(200,"success",x);}}
