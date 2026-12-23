variable "location" {
  type    = string
  default = "northeurope"
}

variable "runner_ip" {
  description = "Public IPv4 of the machine running the tests; the only address allowed to reach the AKS API and Key Vault."
  type        = string

  validation {
    condition     = can(cidrhost("${var.runner_ip}/32", 0))
    error_message = "runner_ip must be a single IPv4 address."
  }
}

variable "kubernetes_version" {
  type    = string
  default = "1.37"
}

variable "node_vm_size" {
  type    = string
  default = "Standard_D4as_v7"
}

variable "node_count" {
  type    = number
  default = 2
}

variable "postgres_version" {
  description = "Newest major the azurerm provider accepts (Azure already offers 19)."
  type        = string
  default     = "18"
}

variable "postgres_sku" {
  type    = string
  default = "B_Standard_B1ms"
}

variable "service_databases" {
  description = "Service role name to database name; one database per service."
  type        = map(string)
  default = {
    merchant_svc      = "merchant_db"
    payment_svc       = "payment_db"
    orchestration_svc = "orchestration_db"
    mockbank_svc      = "mockbank_db"
  }
}
